package com.campusai.security;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

@Service
public class UsernameChangeService {
    private final JdbcTemplate jdbc;
    private final AccountRecoveryService recovery;
    private final SecretKeySpec codeKey;
    private final SecureRandom random = new SecureRandom();

    public UsernameChangeService(JdbcTemplate jdbc, AccountRecoveryService recovery, JwtService jwt)
            throws GeneralSecurityException {
        this.jdbc = jdbc;
        this.recovery = recovery;
        this.codeKey = new SecretKeySpec(jwt.deriveKey("Campthink/account-username/code/v1"), "HmacSHA256");
    }

    public record State(String username, boolean emailVerified, int cooldownSeconds,
                        String pendingUsername, int expiresInSeconds) {}
    private record Row(String username, String verifiedEmail, int cooldownSeconds, String pendingUsername,
                       String pendingEmail, byte[] codeHash, int expiresInSeconds) {
        State state() {
            boolean pending = pendingUsername != null && pendingEmail != null && pendingEmail.equals(verifiedEmail);
            return new State(username, verifiedEmail != null, cooldownSeconds,
                    pending ? pendingUsername : null, pending ? expiresInSeconds : 0);
        }
    }

    public State state(long userId) { return read(userId).state(); }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public State requestCode(long userId, String username) {
        return requestCode(userId, null, null, username);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public State requestCode(long userId, String sessionId, String role, String username) {
        lock(userId, sessionId, role);
        var current = read(userId);
        canChange(current);
        if (current.verifiedEmail() == null) throw error(HttpStatus.CONFLICT, "请先验证找回邮箱");
        if (username.equalsIgnoreCase(current.username()))
            throw error(HttpStatus.BAD_REQUEST, "请输入一个不同的用户名");
        if (!jdbc.queryForList("SELECT id FROM users WHERE username = ? LIMIT 1", Long.class, username).isEmpty())
            throw error(HttpStatus.CONFLICT, "用户名已被使用");
        if (current.state().expiresInSeconds() > 540)
            throw error(HttpStatus.TOO_MANY_REQUESTS, "验证码刚发出，1 分钟后可重发");

        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        jdbc.update("""
                INSERT INTO account_username_changes (user_id, pending_username, pending_email, code_hash, expires_at)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP + INTERVAL 10 MINUTE)
                ON DUPLICATE KEY UPDATE pending_username=VALUES(pending_username), pending_email=VALUES(pending_email),
                    code_hash=VALUES(code_hash), expires_at=VALUES(expires_at)
                """, userId, username, current.verifiedEmail(), digest(userId, username, current.verifiedEmail(), code));
        recovery.sendUsernameChangeCode(current.verifiedEmail(), code);
        return read(userId).state();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public State confirm(long userId, String code) {
        return confirm(userId, null, null, code);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public State confirm(long userId, String sessionId, String role, String code) {
        lock(userId, sessionId, role);
        var current = read(userId);
        canChange(current);
        if (current.codeHash() == null || current.pendingUsername() == null)
            throw error(HttpStatus.BAD_REQUEST, "请先发送验证码");
        if (current.expiresInSeconds() <= 0)
            throw error(HttpStatus.BAD_REQUEST, "验证码已过期，请重新发送");
        if (current.verifiedEmail() == null || !current.verifiedEmail().equals(current.pendingEmail()))
            throw error(HttpStatus.CONFLICT, "找回邮箱已变更，请重新发送验证码");
        if (!MessageDigest.isEqual(current.codeHash(),
                digest(userId, current.pendingUsername(), current.verifiedEmail(), code)))
            throw error(HttpStatus.BAD_REQUEST, "验证码不正确");
        try {
            jdbc.update("UPDATE users SET username = ? WHERE id = ?", current.pendingUsername(), userId);
        } catch (DuplicateKeyException unavailable) {
            throw error(HttpStatus.CONFLICT, "用户名已被使用，请选择其他用户名");
        }
        jdbc.update("""
                UPDATE account_username_changes SET last_changed_at=CURRENT_TIMESTAMP, pending_username=NULL,
                    pending_email=NULL, code_hash=NULL, expires_at=NULL WHERE user_id=?
                """, userId);
        return read(userId).state();
    }

    private Row read(long userId) {
        return jdbc.query("""
                SELECT u.username, e.email, c.pending_username, c.pending_email, c.code_hash,
                       TIMESTAMPDIFF(SECOND, CURRENT_TIMESTAMP, DATE_ADD(c.last_changed_at, INTERVAL 30 DAY)) AS cooldown,
                       TIMESTAMPDIFF(SECOND, CURRENT_TIMESTAMP, c.expires_at) AS remaining
                FROM users u
                LEFT JOIN account_emails e ON e.user_id=u.id
                LEFT JOIN account_username_changes c ON c.user_id=u.id
                WHERE u.id=? AND u.status=1
                """, row -> {
            if (!row.next()) throw error(HttpStatus.UNAUTHORIZED, "请重新登录");
            return new Row(row.getString("username"), row.getString("email"), Math.max(0, row.getInt("cooldown")),
                    row.getString("pending_username"), row.getString("pending_email"), row.getBytes("code_hash"),
                    Math.max(0, row.getInt("remaining")));
        }, userId);
    }

    private void lock(long userId, String sessionId, String role) {
        var roles = jdbc.queryForList("SELECT role FROM users WHERE id=? AND status=1 FOR UPDATE", String.class, userId);
        if (roles.isEmpty() || (role != null && !role.equals(roles.get(0))))
            throw error(HttpStatus.UNAUTHORIZED, "请重新登录");
        if (sessionId != null && !sessionId.isBlank() && com.campusai.database.DatabaseTables.exists(jdbc, "auth_sessions")) {
            var active = jdbc.queryForList(
                    "SELECT id FROM auth_sessions WHERE id=? AND user_id=? AND revoked_at IS NULL AND expires_at > NOW() FOR UPDATE",
                    String.class, sessionId, userId);
            if (active.isEmpty()) throw error(HttpStatus.UNAUTHORIZED, "登录会话已失效，请重新登录");
        }
    }

    private void canChange(Row row) {
        if (row.cooldownSeconds() > 0)
            throw error(HttpStatus.TOO_MANY_REQUESTS, "用户名每 30 天可修改一次");
    }

    private byte[] digest(long userId, String username, String email, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(codeKey);
            return mac.doFinal((userId + "\n" + username + "\n" + email + "\n" + code).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Username code signer is unavailable", error);
        }
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
