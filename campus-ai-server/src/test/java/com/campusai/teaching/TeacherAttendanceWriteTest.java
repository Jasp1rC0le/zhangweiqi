package com.campusai.teaching;

import com.campusai.exception.UnauthorizedException;
import com.campusai.mapper.UserMapper;
import com.campusai.security.AuthSessionService;
import com.campusai.security.JwtService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class TeacherAttendanceWriteTest {
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TransactionConfig {}

    private static final long TEACHER = 5;
    private static final String ACTIVE = "active-teacher-fixture";
    private static final String REVOKED = "revoked-teacher-fixture";
    private final TeachingServiceTest fixture = new TeachingServiceTest();
    private AnnotationConfigApplicationContext context;
    private TeacherAttendanceWrite writes;
    private ClassCheckInService checkIns;
    private TeachingService teaching;
    private String lesson;

    @BeforeEach void setup() throws Exception {
        fixture.setup();
        fixture.migration("2026-11-20-teaching-bulk-attendance-receipts.sql");
        fixture.migration("2026-11-22-teaching-bulk-attendance-undo.sql");
        fixture.db.execute("CREATE TABLE auth_sessions (id VARCHAR(36) PRIMARY KEY,user_id BIGINT,expires_at TIMESTAMP,revoked_at TIMESTAMP)");
        var now = LocalDateTime.now();
        var expiry = Timestamp.valueOf(now.plusDays(1));
        fixture.db.update("INSERT INTO auth_sessions VALUES (?,?,?,NULL)", ACTIVE, TEACHER, expiry);
        fixture.db.update("INSERT INTO auth_sessions VALUES (?,?,?,?)", REVOKED, TEACHER, expiry, Timestamp.valueOf(now));
        lesson = fixture.lesson(fixture.classA);
        fixture.clock.value = Instant.parse("2026-10-14T02:05:00Z");

        context = new AnnotationConfigApplicationContext();
        context.register(TransactionConfig.class);
        context.registerBean(PlatformTransactionManager.class, fixture.tx::getTransactionManager);
        context.registerBean(AuthSessionService.class, () -> new AuthSessionService(
                fixture.db, mock(UserMapper.class), mock(JwtService.class), 30));
        context.registerBean(TeachingService.class, () -> fixture.service);
        context.registerBean(ClassCheckInService.class, () -> new ClassCheckInService(context.getBean(TeachingService.class),
                new CheckInRoundStore(fixture.db, new ObjectMapper(), "isolated teacher fixture"), context.getBean(AuthSessionService.class)));
        context.register(TeacherAttendanceWrite.class);
        context.refresh();
        writes = context.getBean(TeacherAttendanceWrite.class);
        checkIns = context.getBean(ClassCheckInService.class);
        teaching = context.getBean(TeachingService.class);
    }

    @AfterEach void tearDown() {
        if (context != null) context.close();
    }

    @Test void revokedSessionCannotPublishOrCloseAnAttendanceRound() {
        var center = new ClassCheckInService.Position(39d, 117d, 10d);
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.QR, center, null,
                UUID.randomUUID().toString(), null);
        assertThrows(UnauthorizedException.class, () -> writes.execute(TEACHER, REVOKED,
                () -> checkIns.start(TEACHER, lesson, start)));
        assertNull(checkIns.teacher(TEACHER, lesson).round());
        assertEquals(0, fixture.db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_round_results", Integer.class));

        var opened = writes.execute(TEACHER, ACTIVE, () -> checkIns.start(TEACHER, lesson, start));
        String roundId = opened.round().id();
        assertThrows(UnauthorizedException.class, () -> writes.execute(TEACHER, REVOKED,
                () -> checkIns.end(TEACHER, lesson, roundId)));
        assertEquals(roundId, checkIns.teacher(TEACHER, lesson).round().id());
        assertNull(checkIns.teacher(TEACHER, lesson).roundReceipt().endedAt());

        var closed = writes.execute(TEACHER, ACTIVE, () -> checkIns.end(TEACHER, lesson, roundId));
        assertNull(closed.round());
        assertEquals(roundId, closed.roundReceipt().roundId());
    }

    @Test void revokedSessionCannotCommitManualMarksBulkMarksOrAnUndo() {
        var before = teaching.detail(TEACHER, "TEACHER", lesson);
        var marks = new TeachingService.RollCall(before.lesson().revision(),
                List.of(new TeachingService.Mark(before.entries().get(0).studentId(), "ON_TIME")), "", false);
        assertThrows(UnauthorizedException.class, () -> writes.execute(TEACHER, REVOKED,
                () -> teaching.mark(TEACHER, lesson, marks)));
        assertThrows(UnauthorizedException.class, () -> writes.execute(TEACHER, REVOKED,
                () -> teaching.markPage(TEACHER, lesson, marks, 0, 50, "")));
        assertEquals(before.lesson().revision(), teaching.detail(TEACHER, "TEACHER", lesson).lesson().revision());
        assertEquals(0, fixture.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit", Integer.class));

        var preview = teaching.previewBulkAttendance(TEACHER, lesson, null);
        String requestId = UUID.randomUUID().toString();
        var input = new TeachingService.BulkAttendanceInput(preview.revision(), null, preview.count(), requestId);
        assertThrows(UnauthorizedException.class, () -> writes.execute(TEACHER, REVOKED,
                () -> teaching.recordBulkAttendance(TEACHER, lesson, input)));
        assertEquals(preview, teaching.previewBulkAttendance(TEACHER, lesson, null));
        assertEquals(0, fixture.db.queryForObject("SELECT COUNT(*) FROM teaching_bulk_attendance_receipts", Integer.class));

        var saved = writes.execute(TEACHER, ACTIVE, () -> teaching.recordBulkAttendance(TEACHER, lesson, input));
        assertTrue(saved.reversible());
        assertThrows(UnauthorizedException.class, () -> writes.execute(TEACHER, REVOKED,
                () -> teaching.undoBulkAttendance(TEACHER, lesson, requestId)));
        assertEquals(saved, teaching.bulkAttendanceReceipt(TEACHER, lesson, requestId));
        assertEquals(0, teaching.previewBulkAttendance(TEACHER, lesson, null).count());

        var undone = writes.execute(TEACHER, ACTIVE, () -> teaching.undoBulkAttendance(TEACHER, lesson, requestId));
        assertNotNull(undone.undoneRevision());
        assertEquals(preview.count(), teaching.previewBulkAttendance(TEACHER, lesson, null).count());
    }
}
