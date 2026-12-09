package com.campusai.security;

import com.campusai.controller.AuthController;
import com.campusai.service.AuthService;
import com.campusai.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PasswordResetDispatcherTest {
    @Test
    void publicResponseCompletesBeforeSmtpFailureAndMatchesUnresolvedIdentity() throws Exception {
        AccountRecoveryService recovery = mock(AccountRecoveryService.class);
        var database = fixture();
        PasswordResetDispatcher dispatcher = database.dispatcher(recovery);
        dispatcher.start();
        AuthController controller = new AuthController(mock(AuthService.class), mock(UserService.class),
                mock(JwtService.class), mock(AuthSessionService.class), mock(AuthCookieFactory.class),
                mock(LoginThrottle.class), recovery, dispatcher);
        var sending = new CountDownLatch(1);
        var failSend = new CountDownLatch(1);
        var unknownHandled = new CountDownLatch(1);
        doAnswer(call -> {
            sending.countDown();
            if (!failSend.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("fixture did not release SMTP");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "synthetic SMTP failure");
        }).when(recovery).requestPasswordReset("student", "right@example.invalid");
        doAnswer(call -> {
            unknownHandled.countDown();
            return null;
        }).when(recovery).requestPasswordReset("student", "wrong@example.invalid");
        try {
            var matching = controller.requestPasswordReset(new AuthController.PasswordResetRequest(
                    "student", "right@example.invalid"), new MockHttpServletRequest());
            assertThat(matching.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
            assertThat(matching.getBody()).isNull();
            assertThat(sending.await(5, TimeUnit.SECONDS)).isTrue();
            var unresolved = controller.requestPasswordReset(new AuthController.PasswordResetRequest(
                    "student", "wrong@example.invalid"), new MockHttpServletRequest());
            assertThat(unresolved).isEqualTo(matching);
            assertThat(unknownHandled.getCount()).isEqualTo(1);
            failSend.countDown();
            assertThat(unknownHandled.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            failSend.countDown();
            dispatcher.stop();
            database.close();
        }
    }
    @Test
    void saturatedQueueRejectsEveryIdentityWithTheSameRetryResponse() throws Exception {
        var recovery = mock(AccountRecoveryService.class);
        var database = fixture();
        var dispatcher = database.dispatcher(recovery);
        dispatcher.start();
        var controller = new AuthController(mock(AuthService.class), mock(UserService.class),
                mock(JwtService.class), mock(AuthSessionService.class), mock(AuthCookieFactory.class),
                mock(LoginThrottle.class), recovery, dispatcher);
        var running = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            running.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(recovery).requestPasswordReset("busy", "test@example.invalid");
        try {
            assertThat(dispatcher.request("busy", "test@example.invalid")).isTrue();
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 32; i++) assertThat(dispatcher.request("queued-" + i, "test@example.invalid")).isTrue();
            var first = controller.requestPasswordReset(
                    new AuthController.PasswordResetRequest("student", "right@example.invalid"), new MockHttpServletRequest());
            var second = controller.requestPasswordReset(
                    new AuthController.PasswordResetRequest("other", "wrong@example.invalid"), new MockHttpServletRequest());
            assertThat(first.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(first.getHeaders().getFirst("Retry-After")).isEqualTo("30");
            assertThat(first).isEqualTo(second);
        } finally {
            release.countDown();
            dispatcher.stop();
            database.close();
        }
        verify(recovery, never()).requestPasswordReset(eq("student"), anyString());
    }

    @Test
    void committedWorkSurvivesNewDispatcherAndRetriesWithoutRetainingPlaintext() throws Exception {
        var recovery = mock(AccountRecoveryService.class);
        try (var database = fixture()) {
            var first = database.dispatcher(recovery);
            assertThat(first.request("合成学生", "fixture@example.invalid")).isTrue();
            assertThat(first.request("合成学生", "FIXTURE@EXAMPLE.INVALID")).isTrue();
            assertThat(database.count()).isEqualTo(1);
            byte[] ciphertext = database.jdbc.queryForObject("SELECT payload FROM password_reset_dispatch", byte[].class);
            assertThat(new String(ciphertext, StandardCharsets.UTF_8))
                    .doesNotContain("合成学生", "fixture@example.invalid");
            verifyNoInteractions(recovery);
            first.stop();
            var restarted = database.dispatcher(recovery);
            try {
                doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                        .doNothing().when(recovery).requestPasswordReset("合成学生", "fixture@example.invalid");
                restarted.processDue();
                restarted.processDue();
                assertThat(database.count()).isEqualTo(1);
                verify(recovery, times(1)).requestPasswordReset("合成学生", "fixture@example.invalid");
                database.jdbc.update("UPDATE password_reset_dispatch SET available_at=CURRENT_TIMESTAMP(3)");
                restarted.processDue();
                restarted.processDue();
                assertThat(database.count()).isZero();
                verify(recovery, times(2)).requestPasswordReset("合成学生", "fixture@example.invalid");
            } finally {
                restarted.stop();
            }
        }
    }

    private static QueueFixture fixture() {
        var db = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        var jdbc = new JdbcTemplate(db);
        jdbc.execute("""
                CREATE TABLE password_reset_dispatch (
                    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                    payload VARBINARY(2048) NOT NULL, fingerprint BINARY(32) NOT NULL,
                    available_at TIMESTAMP(3) NOT NULL, expires_at TIMESTAMP(3) NOT NULL
                )
                """);
        return new QueueFixture(db, jdbc);
    }

    private record QueueFixture(org.springframework.jdbc.datasource.embedded.EmbeddedDatabase database,
                                JdbcTemplate jdbc) implements AutoCloseable {
        PasswordResetDispatcher dispatcher(AccountRecoveryService recovery) throws Exception {
            var key = new JwtService(Base64.getEncoder().encodeToString(new byte[32]), 1000);
            return new PasswordResetDispatcher(recovery, jdbc, new DataSourceTransactionManager(database), key);
        }
        int count() {
            return jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_dispatch", Integer.class);
        }
        @Override public void close() { database.shutdown(); }
    }

}
