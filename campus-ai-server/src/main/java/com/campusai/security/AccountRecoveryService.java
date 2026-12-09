package com.campusai.security;

import com.campusai.mapper.UserMapper;
import com.campusai.user.entity.User;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class AccountRecoveryService {
    static final String TEACHER_ACCOUNT_RESET = "TEACHER_ACCOUNT_RESET";
    private static final String ACCOUNT_EMAIL_LAYOUT = readAccountEmailLayout();
    private static final ClassPathResource ACCOUNT_EMAIL_MARK = new ClassPathResource("mail/campthink-mark.png");
    private static final DateTimeFormatter REQUEST_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
            .withZone(ZoneId.of("Asia/Shanghai"));
    private final JdbcTemplate jdbc;
    private final UserMapper users;
    private final PasswordEncoder passwords;
    private final ObjectProvider<JavaMailSender> mailSender;
    private final String smtpHost;
    private final String mailFrom;
    private final String webUrl;
    private final SecureRandom random = new SecureRandom();

    public AccountRecoveryService(JdbcTemplate jdbc, UserMapper users, PasswordEncoder passwords,
            ObjectProvider<JavaMailSender> mailSender,
            @Value("${spring.mail.host:}") String smtpHost,
            @Value("${app.auth.mail-from:}") String mailFrom,
            @Value("${app.auth.public-web-url:http://localhost:5173}") String webUrl) {
        this.jdbc = jdbc;
        this.users = users;
        this.passwords = passwords;
        this.mailSender = mailSender;
        this.smtpHost = smtpHost;
        this.mailFrom = mailFrom;
        this.webUrl = webUrl.replaceAll("/+$", "");
    }

    public record EmailStatus(String email, PendingVerification pending) {}
    public record PendingVerification(String email, int expiresInSeconds) {}

    public EmailStatus emailStatus(Long userId) {
        return jdbc.query("""
                SELECT bound.email, pending.pending_email,
                       TIMESTAMPDIFF(SECOND, CURRENT_TIMESTAMP, pending.expires_at) AS remaining_seconds
                FROM users u
                LEFT JOIN account_emails bound ON bound.user_id = u.id
                LEFT JOIN account_action_tokens pending ON pending.user_id = u.id
                    AND pending.action = 'VERIFY_EMAIL' AND pending.used_at IS NULL
                    AND pending.pending_email IS NOT NULL
                WHERE u.id = ? AND u.status = 1
                ORDER BY pending.expires_at DESC
                LIMIT 1
                """, row -> {
            if (!row.next()) return new EmailStatus(null, null);
            String email = row.getString("pending_email");
            var pending = email == null ? null
                    : new PendingVerification(email, Math.max(0, row.getInt("remaining_seconds")));
            return new EmailStatus(row.getString("email"), pending);
        }, userId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestEmailVerification(Long userId, String rawEmail, String password) {
        if (!lockActiveUser(userId)) throw invalid();
        User user = users.findById(userId);
        if (user == null || user.getStatus() == null || user.getStatus() != 1
                || password == null || password.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(password, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码不正确");
        }
        issueEmailVerification(userId, rawEmail);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestEmailVerificationFromSession(Long userId, String sessionId, String rawEmail) {
        if (!lockActiveUser(userId)) throw invalid();
        boolean isAdmin = "ADMIN".equals(jdbc.queryForList(
                "SELECT role FROM users WHERE id = ?", String.class, userId).stream().findFirst().orElse(null));
        if (isAdmin || lockedVerifiedEmail(userId) != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先输入当前密码确认身份");
        }
        var active = jdbc.queryForList("""
                SELECT id FROM auth_sessions WHERE id = ? AND user_id = ? AND revoked_at IS NULL
                    AND expires_at > CURRENT_TIMESTAMP
                """, String.class, sessionId, userId);
        if (active.isEmpty())
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录状态已失效");
        issueEmailVerification(userId, rawEmail);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestNewAccountEmailVerification(Long userId, String rawEmail) {
        if (!lockActiveUser(userId) || lockedVerifiedEmail(userId) != null) throw invalid();
        issueEmailVerification(userId, rawEmail);
    }

    private void issueEmailVerification(Long userId, String rawEmail) {
        JavaMailSender sender = requireMail();
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        List<Long> existing = jdbc.queryForList(
                "SELECT user_id FROM account_emails WHERE email = ?", Long.class, email);
        if (!existing.isEmpty() && !existing.get(0).equals(userId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该邮箱已被使用");
        }
        String token = newToken();
        jdbc.update("DELETE FROM account_action_tokens WHERE user_id = ? AND action = 'VERIFY_EMAIL'", userId);
        jdbc.update("INSERT INTO account_action_tokens (token_hash, user_id, action, pending_email, expires_at) "
                + "VALUES (?, ?, 'VERIFY_EMAIL', ?, NOW() + INTERVAL 30 MINUTE)", hash(token), userId, email);
        sendLinkEmail(sender, userId, email, token, true);
    }

    private static String readAccountEmailLayout() {
        try {
            return new ClassPathResource("mail/account-message.html").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to read Campthink account email layout", exception);
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void verifyEmail(String rawToken) {
        TokenRow row = consume(rawToken, List.of("VERIFY_EMAIL"), true);
        if (row == null) return; // A confirmed receipt leaves the binding and newer recovery links alone.
        try {
            int changed = jdbc.update("UPDATE account_emails SET email = ?, verified_at = NOW() "
                    + "WHERE user_id = ?", row.pendingEmail(), row.userId());
            if (changed == 0) {
                jdbc.update("INSERT INTO account_emails (user_id, email, verified_at) "
                        + "VALUES (?, ?, NOW())", row.userId(), row.pendingEmail());
            }
        } catch (DataIntegrityViolationException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该邮箱已被其他账户使用");
        }
        // Old-mailbox links must not become valid again if that mailbox is later rebound.
        jdbc.update("DELETE FROM account_action_tokens WHERE user_id = ? AND action IN ('RESET_PASSWORD', ?)",
                row.userId(), TEACHER_ACCOUNT_RESET);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestPasswordReset(String username, String rawEmail) {
        JavaMailSender sender = requireMail();
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        Long userId = recoveryAccount(username, email);
        if (userId == null || !lockActiveUser(userId) || !email.equals(lockedVerifiedEmail(userId))) return;
        String token = newToken();
        jdbc.update("DELETE FROM account_action_tokens WHERE user_id = ? AND action = 'RESET_PASSWORD'",
                userId);
        jdbc.update("INSERT INTO account_action_tokens (token_hash, user_id, action, pending_email, expires_at) "
                + "VALUES (?, ?, 'RESET_PASSWORD', ?, NOW() + INTERVAL 20 MINUTE)", hash(token), userId, email);
        sendLinkEmail(sender, userId, email, token, false);
    }

    private Long recoveryAccount(String username, String email) {
        if (username == null || username.isBlank()) {
            var owners = jdbc.queryForList("SELECT user_id FROM account_emails WHERE email = ?", Long.class, email);
            return owners.isEmpty() ? null : owners.get(0);
        }
        User user = users.findByUsername(username.trim());
        return user != null && Integer.valueOf(1).equals(user.getStatus()) ? user.getId() : null;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resetPassword(String token, String newPassword) {
        AccountPasswordPolicy.validateNew(newPassword);
        TokenRow row = consume(token, List.of("RESET_PASSWORD", TEACHER_ACCOUNT_RESET), false);
        checkResetRecipient(row, lockedVerifiedEmail(row.userId()));
        int changed = jdbc.update("UPDATE users SET password_hash = ? WHERE id = ? AND status = 1",
                passwords.encode(newPassword), row.userId());
        if (changed != 1) throw invalid();
        jdbc.update("UPDATE auth_sessions SET revoked_at = NOW() WHERE user_id = ? AND revoked_at IS NULL",
                row.userId());
        jdbc.update("DELETE FROM account_action_tokens WHERE user_id = ? AND used_at IS NULL AND action IN ('RESET_PASSWORD', ?)",
                row.userId(), TEACHER_ACCOUNT_RESET);
        jdbc.update("DELETE FROM account_action_tokens WHERE user_id = ? AND action = 'VERIFY_EMAIL'", row.userId());
        jdbc.update("DELETE FROM account_action_tokens WHERE user_id = ? AND action IN ('CAL_FEED_5','CAL_FEED_10','CAL_FEED_15','CAL_FEED_30')", row.userId());
        if (com.campusai.database.DatabaseTables.exists(jdbc, "account_username_changes")) {
            jdbc.update("UPDATE account_username_changes SET pending_username = NULL, pending_email = NULL, code_hash = NULL, expires_at = NULL WHERE user_id = ?", row.userId());
        }
    }

    @Transactional(readOnly = true)
    public void checkPasswordResetLink(String rawToken) {
        List<ResetLink> matches = jdbc.query("""
                SELECT t.user_id, t.pending_email, t.action, e.email AS verified_email,
                       t.expires_at <= CURRENT_TIMESTAMP AS expired
                FROM account_action_tokens t
                JOIN users u ON u.id = t.user_id AND u.status = 1
                LEFT JOIN account_emails e ON e.user_id = t.user_id
                WHERE t.token_hash = ? AND t.action IN ('RESET_PASSWORD', ?) AND t.used_at IS NULL
                """, (rs, index) -> new ResetLink(
                        new TokenRow(rs.getLong("user_id"), rs.getString("pending_email"), rs.getString("action")),
                        rs.getString("verified_email"), rs.getBoolean("expired")),
                tokenHash(rawToken), TEACHER_ACCOUNT_RESET);
        if (matches.size() != 1) throw invalid();
        ResetLink match = matches.get(0);
        checkResetRecipient(match.token(), match.verifiedEmail());
        if (match.expired()) throw new ResponseStatusException(HttpStatus.GONE, "重置链接已过期");
    }

    private void checkResetRecipient(TokenRow row, String verifiedEmail) {
        if (TEACHER_ACCOUNT_RESET.equals(row.action())) {
            if (row.pendingEmail() != null || verifiedEmail != null || !activatedTeacher(row.userId())) throw invalid();
        } else if (row.pendingEmail() == null || !row.pendingEmail().equals(verifiedEmail)) {
            throw invalid();
        }
    }

    // Recovery codes for teachers are issued separately by a verified production operator.
    // The public email flow can only create RESET_PASSWORD tokens bound to the verified mailbox.
    private boolean activatedTeacher(Long userId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM teaching_pending_teacher_accounts p
                JOIN teaching_teacher_activation_requests r ON r.user_id=p.user_id AND r.school_id=p.school_id
                JOIN teaching_identities i ON i.user_id=p.user_id AND i.school_id=p.school_id
                JOIN users u ON u.id=p.user_id AND u.school_id=p.school_id
                WHERE p.user_id=? AND p.teaching_role='TEACHER' AND u.status=1 AND r.consumed_at IS NOT NULL
                  AND i.requested_role='TEACHER' AND i.status='APPROVED'
                """, Integer.class, userId);
        return Integer.valueOf(1).equals(count);
    }

    private TokenRow consume(String rawToken, List<String> allowedActions, boolean acceptVerificationReceipt) {
        String digest = tokenHash(rawToken);
        var args = new ArrayList<Object>(allowedActions.size() + 1);
        args.add(digest);
        args.addAll(allowedActions);
        String placeholders = String.join(", ", Collections.nCopies(allowedActions.size(), "?"));
        String pendingOnly = acceptVerificationReceipt ? "" : " AND used_at IS NULL";
        List<TokenRow> rows = jdbc.query("SELECT user_id, pending_email, action FROM account_action_tokens "
                + "WHERE token_hash = ? AND action IN (" + placeholders + ") AND expires_at > NOW()" + pendingOnly,
                (rs, index) -> new TokenRow(rs.getLong("user_id"), rs.getString("pending_email"), rs.getString("action")),
                args.toArray());
        if (rows.size() != 1) throw invalid();
        TokenRow row = rows.get(0);
        // Lock order is always user before token write or mailbox write. Issuance uses the
        // same user row, so a waiting request cannot issue a link to the previous mailbox.
        if (!lockActiveUser(row.userId())) throw invalid();
        int changed = jdbc.update("UPDATE account_action_tokens SET used_at = NOW() "
                + "WHERE token_hash = ? AND action = ? AND used_at IS NULL AND expires_at > NOW()",
                digest, row.action());
        if (changed == 1) return row;
        if (acceptVerificationReceipt && confirmedEmailReceipt(digest, row.userId())) return null;
        throw invalid();
    }

    private boolean confirmedEmailReceipt(String digest, Long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM account_action_tokens t
                    JOIN account_emails e ON e.user_id = t.user_id AND e.email = t.pending_email
                    WHERE t.token_hash = ? AND t.user_id = ? AND t.action = 'VERIFY_EMAIL'
                        AND t.used_at IS NOT NULL AND t.expires_at > NOW()
                )
                """, Boolean.class, digest, userId));
    }

    private boolean lockActiveUser(Long userId) {
        return !jdbc.queryForList("SELECT id FROM users WHERE id = ? AND status = 1 FOR UPDATE",
                Long.class, userId).isEmpty();
    }

    private String lockedVerifiedEmail(Long userId) {
        List<String> emails = jdbc.queryForList("SELECT email FROM account_emails WHERE user_id = ? FOR UPDATE",
                String.class, userId);
        return emails.isEmpty() ? null : emails.get(0);
    }

    private JavaMailSender requireMail() {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (smtpHost.isBlank() || mailFrom.isBlank() || sender == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "邮箱服务尚未配置，请联系管理员");
        }
        return sender;
    }

    void sendUsernameChangeCode(String email, String code) {
        String action = """
                <p style="display:inline-block;margin:0;padding:10px 16px;border-radius:9px;background:#f2ebf3;color:#48314e;font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:23px;font-size:1.4375rem;font-weight:600;letter-spacing:.16em;line-height:1.35;font-variant-numeric:tabular-nums">%s</p>
                """.formatted(HtmlUtils.htmlEscape(code));
        String description = "在 Campthink 的个人信息页输入下方验证码，即可确认这次用户名修改。";
        String plain = description + "验证码在 10 分钟内有效。\n\n" + code
                + "\n\n若非本人操作，请忽略这封邮件。";
        sendAccountEmail(requireMail(), email, "Campthink 用户名修改验证码", "验证用户名修改",
                description, action, "", "请忽略这封邮件，并且不要向他人提供验证码。没有使用验证码，用户名就不会变更。",
                requestDetails(null, email, 10), plain);
    }

    private void sendLinkEmail(JavaMailSender sender, Long userId, String email, String token,
            boolean verification) {
        String title = verification ? "验证邮箱" : "重置密码";
        String subject = verification ? "验证 Campthink 邮箱" : "重置 Campthink 密码";
        String description = verification ? "你发起了找回邮箱绑定。使用下方链接确认后，该邮箱可用于找回账号密码。"
                : "你发起了密码重置。打开下方链接，在 Campthink 官网上设置新密码。";
        String link = webUrl + (verification ? "/verify-email#token=" : "/reset-password#token=") + token;
        String plain = verification
                ? "你正在为 Campthink 账号绑定找回邮箱，请在30分钟内打开以下链接：\n"
                    + link + "\n\n请勿转发此链接。若非本人操作，请忽略本邮件；未点击验证不会完成邮箱绑定。"
                : "你申请了 Campthink 密码重置，请在20分钟内打开以下链接：\n"
                    + link + "\n\n请勿转发此链接。若非本人操作，请忽略本邮件；未确认重置不会更改密码。";
        String safety = verification
                ? "请忽略这封邮件。找回邮箱只有在完成验证后才会更新。若怀疑账号被他人使用，请到官网核对登录会话。"
                : "请忽略这封邮件。密码只有在你设置新密码后才会更新。若怀疑账号被他人使用，请到官网核对登录会话。";
        String escapedLink = HtmlUtils.htmlEscape(link);
        String action = """
                <table role="presentation" cellspacing="0" cellpadding="0">
                  <tr><td bgcolor="#563b61" style="border-radius:9px">
                    <a href="%s" style="display:inline-block;padding:12px 20px;background:#563b61;color:#fff;border-radius:9px;font-size:16px;font-size:1rem;font-weight:bold;line-height:1.4;text-decoration:none">%s</a>
                  </td></tr>
                </table>
                """.formatted(escapedLink, HtmlUtils.htmlEscape(title));
        String fallback = """
                <p style="margin:14px 0 3px;color:#59505d;font-size:13px;font-size:.8125rem;line-height:1.55">按钮无法打开时，可将下方链接复制到浏览器。请妥善保管此链接。</p>
                <p style="margin:0;word-break:break-all;overflow-wrap:anywhere;font-size:13px;font-size:.8125rem;line-height:1.5"><a href="%s" style="color:#543d5b;text-decoration:underline">%s</a></p>
                """.formatted(escapedLink, escapedLink);
        try {
            sendAccountEmail(sender, email, subject, title, description, action, fallback, safety,
                    requestDetails(userId, email, verification ? 30 : 20), plain);
        } catch (ResponseStatusException failure) {
            jdbc.update("DELETE FROM account_action_tokens WHERE token_hash = ?", hash(token));
            throw failure;
        }
    }

    private Map<String, String> requestDetails(Long userId, String email, int minutes) {
        Map<String, String> details = new LinkedHashMap<>();
        if (userId != null) {
            User user = users.findById(userId);
            if (user != null && user.getUsername() != null && !user.getUsername().isBlank()) {
                details.put("涉及账号", mask(user.getUsername()));
            }
        }
        int separator = email.lastIndexOf('@');
        details.put("收件邮箱", separator > 0 ? mask(email.substring(0, separator)) + email.substring(separator) : "…");
        details.put("申请时间", REQUEST_TIME.format(Instant.now()) + "（北京时间）");
        details.put("有效期", minutes + " 分钟");
        return details;
    }

    private static String mask(String text) {
        int length = text.codePointCount(0, text.length());
        if (length < 2) return "…";
        int first = text.offsetByCodePoints(0, 1);
        String last = length > 2 ? text.substring(text.offsetByCodePoints(text.length(), -1)) : "";
        return text.substring(0, first) + "…" + last;
    }

    private void sendAccountEmail(JavaMailSender sender, String email, String subject, String title,
            String description, String actionHtml, String fallback, String safety,
            Map<String, String> details, String plain) {
        var rows = new StringBuilder();
        var plainDetails = new StringBuilder();
        details.forEach((label, value) -> {
            rows.append("""
                    <tr>
                      <th scope="row" align="left" valign="top" style="padding:4px 10px 4px 0;color:#665c68;font-size:13px;font-size:.8125rem;font-weight:500;line-height:1.5">%s</th>
                      <td valign="top" style="padding:4px 0;color:#3b3242;word-break:break-word;font-size:13px;font-size:.8125rem;line-height:1.5">%s</td>
                    </tr>
                    """.formatted(HtmlUtils.htmlEscape(label), HtmlUtils.htmlEscape(value)));
            if (!label.equals("有效期")) plainDetails.append(label).append(' ').append(value).append('\n');
        });
        String html = ACCOUNT_EMAIL_LAYOUT.replace("{{title}}", HtmlUtils.htmlEscape(title))
                .replace("{{description}}", HtmlUtils.htmlEscape(description))
                .replace("{{website}}", HtmlUtils.htmlEscape(webUrl))
                .replace("{{sessions}}", HtmlUtils.htmlEscape(webUrl + "/account#sessions"))
                .replace("{{help}}", HtmlUtils.htmlEscape(webUrl + "/feedback"))
                .replace("{{security}}", HtmlUtils.htmlEscape(safety))
                .replace("{{details}}", rows.toString())
                .replace("{{action}}", actionHtml)
                .replace("{{fallback}}", fallback);
        String text = plain + "\n\n请求详情\n" + plainDetails
                + "\n登录会话 " + webUrl + "/account#sessions\n帮助与反馈 " + webUrl + "/feedback";
        try {
            var message = sender.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            var from = new InternetAddress(mailFrom, true);
            if (from.getPersonal() == null || from.getPersonal().isBlank()) {
                from.setPersonal("Campthink", StandardCharsets.UTF_8.name());
            }
            helper.setFrom(from);
            helper.setTo(email);
            helper.setSubject(subject);
            helper.setText(text, html);
            helper.addInline("campthink-mark", ACCOUNT_EMAIL_MARK, "image/png");
            sender.send(message);
        } catch (MailException | MessagingException | UnsupportedEncodingException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "邮件发送失败，请稍后再试");
        }
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }

    private String tokenHash(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 128) throw invalid();
        return hash(rawToken);
    }

    private ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "验证链接无效或已过期");
    }

    private record TokenRow(Long userId, String pendingEmail, String action) {}
    private record ResetLink(TokenRow token, String verifiedEmail, boolean expired) {}
}
