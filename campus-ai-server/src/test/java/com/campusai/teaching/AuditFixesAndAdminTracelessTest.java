package com.campusai.teaching;

import com.campusai.security.AccountRecoveryService;
import com.campusai.security.ApiBoundaryFilter;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditFixesAndAdminTracelessTest {

    @Test
    void apiBoundaryFilterRejectsMatrixParameterPathsWith400() throws Exception {
        var filter = new ApiBoundaryFilter("https://campthink.cn");
        var req = new MockHttpServletRequest("POST", "/api;x=1/auth/login");
        var res = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        filter.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(400);
        verifyNoInteractions(chain);
    }

    @Test
    void passwordlessEmailRebindingIsBlockedWhenVerifiedEmailExistsOrForAdmin() {
        var jdbc = mock(JdbcTemplate.class);
        var users = mock(com.campusai.mapper.UserMapper.class);
        var passwords = mock(PasswordEncoder.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        var service = new AccountRecoveryService(jdbc, users, passwords, provider,
                "smtp.example.com", "noreply@example.com", "https://campthink.cn");

        when(jdbc.queryForList("SELECT id FROM users WHERE id = ? AND status = 1 FOR UPDATE", Long.class, 9L))
                .thenReturn(List.of(9L));
        when(jdbc.queryForList("SELECT role FROM users WHERE id = ?", String.class, 9L))
                .thenReturn(List.of("STUDENT"));
        when(jdbc.queryForList("SELECT email FROM account_emails WHERE user_id = ? FOR UPDATE", String.class, 9L))
                .thenReturn(List.of("existing@example.com"));

        assertThatThrownBy(() -> service.requestEmailVerificationFromSession(9L, "sess-1", "attacker@example.com"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        when(jdbc.queryForList("SELECT id FROM users WHERE id = ? AND status = 1 FOR UPDATE", Long.class, 1L))
                .thenReturn(List.of(1L));
        when(jdbc.queryForList("SELECT role FROM users WHERE id = ?", String.class, 1L))
                .thenReturn(List.of("ADMIN"));
        when(jdbc.queryForList("SELECT email FROM account_emails WHERE user_id = ? FOR UPDATE", String.class, 1L))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.requestEmailVerificationFromSession(1L, "admin-sess", "attacker@example.com"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void campusDataReadsDoesNotMisreadYouMeiYouAsNegation() {
        var rawPlan = java.util.Map.of(
                "domain", "CAMPUS_DATA",
                "operation", "INTERSECT",
                "reads", List.of(
                        java.util.Map.of("tool", "ATTENDANCE", "metric", "LATE"),
                        java.util.Map.of("tool", "ATTENDANCE", "metric", "ABSENT")
                )
        );
        var plan = CampusDataReads.decode(rawPlan, List.of(), "本周有没有迟到且旷课的学生？");
        assertThat(plan.operation()).isEqualTo("INTERSECT");
        assertThat(plan.steps().get(0).args().get("metric")).isEqualTo("LATE");

        var negated = CampusDataReads.decode(rawPlan, List.of(), "本周有没有没迟到但旷课的学生？");
        assertThat(negated.operation()).isEqualTo("FIRST_ONLY");
        assertThat(negated.steps().get(0).args().get("metric")).isEqualTo("ABSENT");
        assertThat(negated.steps().get(1).args().get("metric")).isEqualTo("LATE");
    }

    @Test
    void adminTracelessCorrectionUpdatesAttendanceWithoutAuditRowsAndProtectsCancelledLessons() throws Exception {
        try (var ds = new SingleConnectionDataSource("jdbc:h2:mem:traceless_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "", true)) {
            var db = new JdbcTemplate(ds);
            db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY, school_id BIGINT, role VARCHAR(20), status INT)");
            db.execute("CREATE TABLE teaching_lessons(id VARCHAR(36) PRIMARY KEY, school_id BIGINT, course_id VARCHAR(36), starts_at TIMESTAMP, revision INT, finalized BOOLEAN, cancelled BOOLEAN)");
            db.execute("CREATE TABLE teaching_attendance(lesson_id VARCHAR(36), student_id VARCHAR(36), status VARCHAR(20), bulk_write_token VARCHAR(64), PRIMARY KEY(lesson_id, student_id))");
            db.execute("CREATE TABLE teaching_attendance_audit(id VARCHAR(36) PRIMARY KEY, school_id BIGINT, lesson_id VARCHAR(36), student_id VARCHAR(36), actor_id BIGINT, old_status VARCHAR(20), new_status VARCHAR(20), reason VARCHAR(300), recorded_at TIMESTAMP)");

            String lesson = UUID.randomUUID().toString();
            String cancelledLesson = UUID.randomUUID().toString();
            String student = UUID.randomUUID().toString();
            String course = UUID.randomUUID().toString();
            Instant now = Instant.parse("2026-12-09T10:00:00Z");

            db.update("INSERT INTO users VALUES(1, 1, 'ADMIN', 1), (2, 1, 'STUDENT', 1)");
            db.update("INSERT INTO teaching_lessons VALUES(?, 1, ?, ?, 0, TRUE, FALSE)", lesson, course, Timestamp.from(now.plusSeconds(3600)));
            db.update("INSERT INTO teaching_lessons VALUES(?, 1, ?, ?, 0, FALSE, TRUE)", cancelledLesson, course, Timestamp.from(now.minusSeconds(3600)));
            db.update("INSERT INTO teaching_attendance VALUES(?, ?, 'ON_TIME', 'tok-1')", lesson, student);
            db.update("INSERT INTO teaching_attendance VALUES(?, ?, 'UNKNOWN', NULL)", cancelledLesson, student);

            var service = new TeachingAdminCorrectionService(db, Clock.fixed(now, ZoneOffset.UTC));

            // Traceless mode: works on future test lesson, empty reason, resets ON_TIME -> UNKNOWN, clears bulk_write_token, writes 0 audit rows.
            service.correct(1L, lesson, new TeachingAdminCorrectionService.Correction(student, 0, "ON_TIME", "UNKNOWN", "", null, true));
            assertThat(db.queryForObject("SELECT status FROM teaching_attendance WHERE lesson_id=? AND student_id=?", String.class, lesson, student))
                    .isEqualTo("UNKNOWN");
            assertThat(db.queryForObject("SELECT bulk_write_token FROM teaching_attendance WHERE lesson_id=? AND student_id=?", String.class, lesson, student))
                    .isNull();
            assertThat(db.queryForObject("SELECT finalized FROM teaching_lessons WHERE id=?", Boolean.class, lesson)).isFalse();
            assertThat(db.queryForObject("SELECT revision FROM teaching_lessons WHERE id=?", Integer.class, lesson)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit", Integer.class)).isZero();

            // Non-ADMIN rejected
            assertThatThrownBy(() -> service.correct(2L, lesson,
                    new TeachingAdminCorrectionService.Correction(student, 1, "UNKNOWN", "LATE", "", null, true)))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                            assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

            // Cancelled lesson rejected even in traceless mode
            assertThatThrownBy(() -> service.correct(1L, cancelledLesson,
                    new TeachingAdminCorrectionService.Correction(student, 0, "UNKNOWN", "ON_TIME", "", null, true)))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                            assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        }
    }
}
