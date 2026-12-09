package com.campusai.security;

import com.campusai.mapper.UserMapper;
import com.campusai.user.entity.User;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import java.sql.ResultSet;
import java.util.List;
import java.util.Properties;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AccountRecoveryServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UserMapper users = mock(UserMapper.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);

    @Test void overlongUtf8ResetPasswordIsRejectedBeforeConsumingAOneTimeLink() {
        assertThatThrownBy(()->configured().resetPassword("opaque-token","密".repeat(25))).hasMessageContaining("密码过长");
        verifyNoInteractions(jdbc,users,passwords);
    }

    @Test
    void refusesToClaimMailWasSentWhenSmtpIsNotConfigured() {
        var service = new AccountRecoveryService(jdbc, users, passwords, provider,
                "", "", "http://localhost:5173");

        assertThatThrownBy(() -> service.requestPasswordReset("student", "a@example.com"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verifyNoInteractions(jdbc, users);
    }

    @Test
    void unknownAccountHasSamePublicResultWithoutSendingMail() {
        JavaMailSender sender = mock(JavaMailSender.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        var service = new AccountRecoveryService(jdbc, users, passwords, provider,
                "smtp.example.com", "noreply@example.com", "https://campus.example.com");

        service.requestPasswordReset("missing", "a@example.com");

        verify(users).findByUsername("missing");
        verifyNoInteractions(sender, jdbc);
    }

    @Test
    void verificationEmailContainsPlainAndHtmlAlternativesAndStoresOnlyHash() throws Exception {
        JavaMailSender sender = mock(JavaMailSender.class);
        MimeMessage mail = new MimeMessage(Session.getInstance(new Properties()));
        when(provider.getIfAvailable()).thenReturn(sender);
        when(sender.createMimeMessage()).thenReturn(mail);
        User user = new User();
        user.setId(9L);
        user.setStatus(1);
        user.setUsername("sample-student");
        user.setPasswordHash("stored-hash");
        when(users.findById(9L)).thenReturn(user);
        allowActiveUser();
        when(passwords.matches("current-password", "stored-hash")).thenReturn(true);
        var service = new AccountRecoveryService(jdbc, users, passwords, provider,
                "smtp.example.com", "Campthink <noreply@example.com>", "https://campus.example.com");

        service.requestEmailVerification(9L, "Student@Example.com", "current-password");

        verify(sender).send(mail);
        assertThat(((InternetAddress) mail.getAllRecipients()[0]).getAddress()).isEqualTo("student@example.com");
        InternetAddress from = (InternetAddress) mail.getFrom()[0];
        assertThat(from.getPersonal()).isEqualTo("Campthink");
        assertThat(from.getAddress()).isEqualTo("noreply@example.com");
        MimeMultipart alternatives = alternatives(mail);
        String plain = (String) alternatives.getBodyPart(0).getContent();
        String html = (String) alternatives.getBodyPart(1).getContent();
        String link = plain.lines().filter(line -> line.startsWith("https://")).findFirst().orElseThrow();
        assertThat(link).startsWith("https://campus.example.com/verify-email#token=");
        assertThat(plain).startsWith("你正在为 Campthink 账号绑定找回邮箱，请在30分钟内打开以下链接：\n"
                + link + "\n\n请勿转发此链接。若非本人操作，请忽略本邮件；未点击验证不会完成邮箱绑定。")
                .contains("涉及账号 s…t", "收件邮箱 s…t@example.com", "（北京时间）")
                .doesNotContain("sample-student");
        assertThat(html).contains("验证邮箱", "30 分钟", "href=\"" + link + "\"", ">" + link + "</a>",
                "请求详情", "非本人操作", "帮助与反馈", "cid:campthink-mark")
                .doesNotContain("sample-student", "favicon.png", "{{");
        mail.saveChanges();
        var logo = relatedParts(mail).getBodyPart(1);
        assertThat(logo.isMimeType("image/png")).isTrue();
        assertThat(logo.getHeader("Content-ID")).containsExactly("<campthink-mark>");
        try (var actual = logo.getInputStream();
             var expected = AccountRecoveryServiceTest.class.getResourceAsStream("/mail/campthink-mark.png")) {
            assertThat(actual.readAllBytes()).isEqualTo(expected.readAllBytes());
        }
        verify(jdbc).update(org.mockito.ArgumentMatchers.contains("INSERT INTO account_action_tokens"),
                org.mockito.ArgumentMatchers.argThat(value -> value instanceof String
                        && ((String) value).length() == 64),
                org.mockito.ArgumentMatchers.eq(9L),
                org.mockito.ArgumentMatchers.eq("student@example.com"));
    }

    private static MimeMultipart alternatives(MimeMessage mail) throws Exception {
        return (MimeMultipart) relatedParts(mail).getBodyPart(0).getContent();
    }

    private static MimeMultipart relatedParts(MimeMessage mail) throws Exception {
        return (MimeMultipart) ((MimeMultipart) mail.getContent()).getBodyPart(0).getContent();
    }

    @Test
    void existingActiveSessionCanRequestVerificationWithoutARecentLoginOrPassword() {
        allowActiveUser();
        JavaMailSender sender = mock(JavaMailSender.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        when(sender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        when(jdbc.queryForList(argThat(sql -> sql.startsWith("SELECT id FROM auth_sessions")
                && sql.contains("revoked_at IS NULL") && sql.contains("expires_at > CURRENT_TIMESTAMP")
                && !sql.contains("created_at")), eq(String.class), eq("old-active-session"), eq(9L)))
                .thenReturn(List.of("old-active-session"));

        new AccountRecoveryService(jdbc, users, passwords, provider,
                "smtp.example.com", "noreply@example.com", "https://campus.example.com")
                .requestEmailVerificationFromSession(9L, "old-active-session", "student@example.com");

        verify(sender).send(any(MimeMessage.class));
        verifyNoInteractions(passwords);
    }

    @Test
    void invalidSessionCannotRequestVerification() {
        allowActiveUser();
        assertThatThrownBy(() -> configured().requestEmailVerificationFromSession(9L, "revoked", "student@example.com"))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verify(jdbc, never()).update(startsWith("INSERT INTO account_action_tokens"), any(), any(), any());
    }

    @Test
    void failedVerificationMailDiscardsTheNewToken() {
        allowActiveUser();
        var service = configured();
        when(jdbc.queryForList(startsWith("SELECT id FROM auth_sessions"), eq(String.class),
                eq("valid-session"), eq(9L))).thenReturn(List.of("valid-session"));
        var sender = provider.getIfAvailable();
        doThrow(new MailSendException("test sender rejected the message"))
                .when(sender).send(any(MimeMessage.class));
        assertThatThrownBy(() -> service.requestEmailVerificationFromSession(9L, "valid-session", "student@example.com"))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(startsWith("INSERT INTO account_action_tokens"), token.capture(),
                eq(9L), eq("student@example.com"));
        verify(jdbc).update("DELETE FROM account_action_tokens WHERE token_hash = ?", token.getValue());
    }

    private void allowActiveUser() {
        when(jdbc.queryForList("SELECT id FROM users WHERE id = ? AND status = 1 FOR UPDATE", Long.class, 9L))
                .thenReturn(List.of(9L));
    }

    private AccountRecoveryService configured() {
        JavaMailSender sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage(Session.getInstance(new Properties())));
        when(provider.getIfAvailable()).thenReturn(sender);
        return new AccountRecoveryService(jdbc, users, passwords, provider,
                "smtp.example.com", "noreply@example.com", "https://campus.example.com");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void tokenRow(String pendingEmail, String action) throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("user_id")).thenReturn(9L);
        when(row.getString("pending_email")).thenReturn(pendingEmail);
        when(row.getString("action")).thenReturn(action);
        when(jdbc.query(startsWith("SELECT user_id, pending_email"), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(call -> List.of(((RowMapper) call.getArgument(1)).mapRow(row, 0)));
        when(jdbc.update(startsWith("UPDATE account_action_tokens SET used_at"), anyString(), anyString())).thenReturn(1);
    }

    @Test
    void verificationRejectsDisabledAccountBeforeConsumingLink() throws Exception {
        tokenRow("new@example.com", "VERIFY_EMAIL");
        var service = configured();
        assertThatThrownBy(() -> service.verifyEmail("opaque-token"))
                .isInstanceOf(ResponseStatusException.class);
        verify(jdbc, never()).update(startsWith("UPDATE account_action_tokens SET used_at"), anyString(), anyString());
        verify(jdbc, never()).update(startsWith("INSERT INTO account_emails"), any(), any());
    }

    @Test
    void passwordResetRemembersItsVerifiedRecipientAndUsesTheAccountMailLayout() throws Exception {
        var service = configured();
        User user = new User(); user.setId(9L); user.setStatus(1);
        when(users.findByUsername("student")).thenReturn(user);
        allowActiveUser();
        when(jdbc.queryForList("SELECT email FROM account_emails WHERE user_id = ? FOR UPDATE", String.class, 9L))
                .thenReturn(List.of("old@example.com"));
        service.requestPasswordReset("student", "Old@Example.com");
        verify(jdbc).update(startsWith("INSERT INTO account_action_tokens (token_hash, user_id, action, pending_email"),
                anyString(), eq(9L), eq("old@example.com"));
        ArgumentCaptor<MimeMessage> receipt = ArgumentCaptor.forClass(MimeMessage.class);
        verify(provider.getIfAvailable()).send(receipt.capture());
        MimeMessage mail = receipt.getValue();
        assertThat(mail.getSubject()).isEqualTo("重置 Campthink 密码");
        assertThat(((InternetAddress) mail.getAllRecipients()[0]).getAddress()).isEqualTo("old@example.com");
        assertThat(((InternetAddress) mail.getFrom()[0]).getPersonal()).isEqualTo("Campthink");
        MimeMultipart parts = alternatives(mail);
        String plain = (String) parts.getBodyPart(0).getContent();
        String link = plain.lines().filter(line -> line.startsWith("https://")).findFirst().orElseThrow();
        assertThat(link).startsWith("https://campus.example.com/reset-password#token=");
        assertThat(plain).startsWith("你申请了 Campthink 密码重置，请在20分钟内打开以下链接：\n"
                + link + "\n\n请勿转发此链接。若非本人操作，请忽略本邮件；未确认重置不会更改密码。")
                .contains("收件邮箱 o…d@example.com", "帮助与反馈");
        assertThat((String) parts.getBodyPart(1).getContent())
                .contains("重置密码", "20 分钟", "href=\"" + link + "\"", ">" + link + "</a>", "申请时间")
                .doesNotContain("{{");
    }

    @Test
    void usernameChangeEmailRetainsLeadingZerosAndUsesTheAccountMailLayout() throws Exception {
        configured().sendUsernameChangeCode("mailbox@example.com", "004217");

        ArgumentCaptor<MimeMessage> receipt = ArgumentCaptor.forClass(MimeMessage.class);
        verify(provider.getIfAvailable()).send(receipt.capture());
        MimeMessage mail = receipt.getValue();
        assertThat(mail.getSubject()).isEqualTo("Campthink 用户名修改验证码");
        assertThat(((InternetAddress) mail.getFrom()[0]).getPersonal()).isEqualTo("Campthink");
        MimeMultipart parts = alternatives(mail);
        assertThat((String) parts.getBodyPart(0).getContent()).contains("004217", "10 分钟");
        assertThat((String) parts.getBodyPart(1).getContent())
                .contains(">004217</p>", "10 分钟").doesNotContain("verify-email#token=", "{{");
    }

    @Test
    void legacyResetWithoutRecipientIsRejected() throws Exception {
        tokenRow(null, "RESET_PASSWORD"); allowActiveUser();
        var service = configured();
        assertThatThrownBy(() -> service.resetPassword("opaque-token", "new-password"))
                .isInstanceOf(ResponseStatusException.class);
        verify(passwords, never()).encode(any());
    }

    @Test
    void resetRecipientMustStillMatchCurrentMailbox() throws Exception {
        tokenRow("old@example.com", "RESET_PASSWORD"); allowActiveUser();
        when(jdbc.queryForList("SELECT email FROM account_emails WHERE user_id = ? FOR UPDATE", String.class, 9L))
                .thenReturn(List.of("new@example.com"));
        var service = configured();
        assertThatThrownBy(() -> service.resetPassword("opaque-token", "new-password"))
                .isInstanceOf(ResponseStatusException.class);
        verify(passwords, never()).encode(any());
    }

    @Test
    void verifiedMailboxChangeDeletesAllOlderResetLinks() throws Exception {
        tokenRow("new@example.com", "VERIFY_EMAIL"); allowActiveUser();
        configured().verifyEmail("opaque-token");
        verify(jdbc).update("DELETE FROM account_action_tokens WHERE user_id = ? AND action IN ('RESET_PASSWORD', ?)",
                9L, AccountRecoveryService.TEACHER_ACCOUNT_RESET);
    }

    @Test
    void emailVerificationCanConfirmAnExistingReceiptWithoutRebinding() throws Exception {
        tokenRow("new@example.com", "VERIFY_EMAIL");
        allowActiveUser();
        when(jdbc.update(startsWith("UPDATE account_action_tokens SET used_at"), anyString(), anyString())).thenReturn(0);
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"), eq(Boolean.class), anyString(), eq(9L))).thenReturn(true);

        configured().verifyEmail("opaque-token");

        verify(jdbc, never()).update(startsWith("UPDATE account_emails"), any(), any());
        verify(jdbc, never()).update(startsWith("INSERT INTO account_emails"), any(), any());
        verify(jdbc, never()).update(startsWith("DELETE FROM account_action_tokens"), any(), any());
    }

    @Test
    void emailVerificationRejectsAUsedLinkWithoutACurrentReceipt() throws Exception {
        tokenRow("old@example.com", "VERIFY_EMAIL");
        allowActiveUser();
        when(jdbc.update(startsWith("UPDATE account_action_tokens SET used_at"), anyString(), anyString())).thenReturn(0);
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"), eq(Boolean.class), anyString(), eq(9L))).thenReturn(false);

        assertThatThrownBy(() -> configured().verifyEmail("opaque-token")).isInstanceOf(ResponseStatusException.class);
        verify(jdbc, never()).update(startsWith("UPDATE account_emails"), any(), any());
    }

    @Test
    void passwordResetDeletesPendingMailboxChangeLinks() throws Exception {
        tokenRow("current@example.com", "RESET_PASSWORD"); allowActiveUser();
        when(jdbc.queryForList("SELECT email FROM account_emails WHERE user_id = ? FOR UPDATE", String.class, 9L))
                .thenReturn(List.of("current@example.com"));
        when(passwords.encode("new-password")).thenReturn("encoded");
        when(jdbc.update("UPDATE users SET password_hash = ? WHERE id = ? AND status = 1", "encoded", 9L)).thenReturn(1);
        configured().resetPassword("opaque-token", "new-password");
        verify(jdbc).update("DELETE FROM account_action_tokens WHERE user_id = ? AND action = 'VERIFY_EMAIL'", 9L);
        verify(jdbc).update("DELETE FROM account_action_tokens WHERE user_id = ? AND action IN ('CAL_FEED_5','CAL_FEED_10','CAL_FEED_15','CAL_FEED_30')", 9L);
    }

    @Test
    void approvedActivatedTeacherWithoutMailboxCanSetAPasswordAndRevokeSessions() throws Exception {
        tokenRow(null, AccountRecoveryService.TEACHER_ACCOUNT_RESET);
        allowActiveUser();
        when(jdbc.queryForObject(contains("teaching_pending_teacher_accounts"), eq(Integer.class), eq(9L)))
                .thenReturn(1);
        when(passwords.encode("new-password")).thenReturn("encoded");
        when(jdbc.update("UPDATE users SET password_hash = ? WHERE id = ? AND status = 1", "encoded", 9L)).thenReturn(1);
        configured().resetPassword("operator-issued-token", "new-password");
        verify(jdbc).update(startsWith("UPDATE account_action_tokens SET used_at"), anyString(),
                eq(AccountRecoveryService.TEACHER_ACCOUNT_RESET));
        verify(jdbc).update(startsWith("UPDATE auth_sessions SET revoked_at"), eq(9L));
        verify(jdbc, never()).update(contains("teaching_identities"), any(Object[].class));
    }

    @Test
    void operatorTokenCannotResetAnAccountWithoutAnApprovedActivatedTeacherIdentity() throws Exception {
        tokenRow(null, AccountRecoveryService.TEACHER_ACCOUNT_RESET);
        allowActiveUser();
        when(jdbc.queryForObject(contains("teaching_pending_teacher_accounts"), eq(Integer.class), eq(9L)))
                .thenReturn(0);
        assertThatThrownBy(() -> configured().resetPassword("operator-issued-token", "new-password"))
                .isInstanceOf(ResponseStatusException.class);
        verify(passwords, never()).encode(any());
    }

    @Test
    void operatorTokenCannotOverrideARecentlyVerifiedMailbox() throws Exception {
        tokenRow(null, AccountRecoveryService.TEACHER_ACCOUNT_RESET);
        allowActiveUser();
        when(jdbc.queryForList("SELECT email FROM account_emails WHERE user_id = ? FOR UPDATE", String.class, 9L))
                .thenReturn(List.of("verified@example.com"));
        assertThatThrownBy(() -> configured().resetPassword("operator-issued-token", "new-password"))
                .isInstanceOf(ResponseStatusException.class);
        verify(passwords, never()).encode(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void resetLinkCheckIsReadOnlyAndDistinguishesExpiry() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("user_id")).thenReturn(9L);
        when(row.getString("action")).thenReturn("RESET_PASSWORD");
        when(row.getString("pending_email")).thenReturn("bound@example.invalid");
        when(row.getString("verified_email")).thenReturn("bound@example.invalid");
        when(row.getBoolean("expired")).thenReturn(false, true);
        when(jdbc.query(startsWith("SELECT t.user_id"), any(RowMapper.class), anyString(), eq(AccountRecoveryService.TEACHER_ACCOUNT_RESET)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(row, 0)));

        var service = configured();
        service.checkPasswordResetLink("opaque-token");
        assertThatThrownBy(() -> service.checkPasswordResetLink("opaque-token"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.GONE));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verifyNoInteractions(users, passwords, provider);
    }

    @Test
    void allTokenWritersHaveOneTransactionalBoundary() throws Exception {
        for (String name : List.of("requestEmailVerification", "verifyEmail", "requestPasswordReset", "resetPassword")) {
            var method = java.util.Arrays.stream(AccountRecoveryService.class.getMethods()).filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            var transaction = method.getAnnotation(Transactional.class);
            assertThat(transaction).isNotNull();
            assertThat(transaction.isolation()).isEqualTo(Isolation.READ_COMMITTED);
        }
    }
}
