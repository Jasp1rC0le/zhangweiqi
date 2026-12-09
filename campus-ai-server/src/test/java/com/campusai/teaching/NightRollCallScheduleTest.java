package com.campusai.teaching;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NightRollCallScheduleTest {
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private NightRollCallService service;
    private NightRollCallDeviceReviews reviews;

    @BeforeEach void prepare() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        db.execute("CREATE TABLE schools (id BIGINT PRIMARY KEY,code VARCHAR,status INT)");
        db.execute("CREATE TABLE teaching_classes (id VARCHAR PRIMARY KEY,school_id BIGINT,name VARCHAR)");
        db.execute("CREATE TABLE teaching_students (id VARCHAR PRIMARY KEY,school_id BIGINT,class_id VARCHAR)");
        db.execute("CREATE TABLE teaching_student_lifecycle (school_id BIGINT,student_id VARCHAR,status VARCHAR)");
        db.execute("CREATE TABLE teaching_intake_memberships (school_id BIGINT,student_id VARCHAR,class_id VARCHAR,status VARCHAR)");
        db.execute("CREATE TABLE teaching_night_roll_call_rounds (id VARCHAR PRIMARY KEY,school_id BIGINT,class_id VARCHAR,night_date DATE,"
                + "opened_by BIGINT NOT NULL,opened_at TIMESTAMP NOT NULL,closes_at TIMESTAMP NOT NULL,settled_at TIMESTAMP, UNIQUE(school_id,class_id,night_date))");
        db.execute("CREATE TABLE teaching_night_roll_call_members (round_id VARCHAR,student_id VARCHAR,checked_at TIMESTAMP, PRIMARY KEY(round_id,student_id))");
        db.execute("CREATE TABLE teaching_night_roll_call_device_reviews (round_id VARCHAR)");
        db.execute("CREATE TABLE teaching_day_leave_applications (school_id BIGINT)");
        db.update("INSERT INTO schools VALUES (1,'TSGUAS',1),(2,'OTHER',1),(3,'INACTIVE',0)");
        db.update("INSERT INTO teaching_classes VALUES ('A',1,'本班'),('B',1,'空班'),('C',2,'外校班')");
        db.update("INSERT INTO teaching_students VALUES ('student',1,'A'),('left',1,'A'),('transferred',1,'A'),('other',2,'C')");
        db.update("INSERT INTO teaching_student_lifecycle VALUES (1,'left','LEFT')");
        db.update("INSERT INTO teaching_intake_memberships VALUES (1,'transferred','A','transfer_out')");
        var teaching = new TeachingService(db, new ObjectMapper(), true, Clock.systemUTC(), null, 100, 1000, 0, true, true);
        ReflectionTestUtils.setField(teaching, "intakeEnabled", true);
        reviews = mock(NightRollCallDeviceReviews.class);
        service = new NightRollCallService(db, teaching, new NightRollCallBoundary("39,117;39.01,117;39,117.01"),
                null, reviews, null);
    }

    private void at(String utc) {
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(Instant.parse(utc), ZoneOffset.UTC));
    }

    private int count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private void open(NightRollCallService.ScheduledClass target) {
        tx.executeWithoutResult(status -> service.openScheduledClass(target));
    }

    @Test void aRestartInsideTheWindowCreatesTodaysRostersOnlyAndPreservesExistingResults() {
        at("2026-11-30T12:59:59.999Z");
        assertTrue(service.dueClasses().isEmpty());
        at("2026-11-30T13:57:00Z");
        var candidates = service.dueClasses();
        assertEquals(1, candidates.size());
        var target = candidates.get(0);
        assertEquals("A", target.classId());
        open(target);
        assertEquals(Timestamp.from(Instant.parse("2026-11-30T13:00:00Z")),
                db.queryForObject("SELECT opened_at FROM teaching_night_roll_call_rounds", Timestamp.class));
        assertEquals(Timestamp.from(Instant.parse("2026-11-30T14:30:00Z")),
                db.queryForObject("SELECT closes_at FROM teaching_night_roll_call_rounds", Timestamp.class));
        assertEquals(0L, db.queryForObject("SELECT opened_by FROM teaching_night_roll_call_rounds", Long.class));
        assertEquals("student", db.queryForObject("SELECT student_id FROM teaching_night_roll_call_members", String.class));
        db.update("UPDATE teaching_night_roll_call_members SET checked_at=?", Timestamp.from(Instant.parse("2026-11-30T13:58:00Z")));
        db.update("INSERT INTO teaching_students VALUES ('new',1,'A')");
        open(target);
        assertTrue(service.dueClasses().isEmpty());
        assertEquals(1, count("teaching_night_roll_call_members WHERE checked_at IS NOT NULL"));
        at("2026-12-01T13:00:00Z");
        var next = service.dueClasses();
        assertEquals(1, next.size());
        open(next.get(0));
        assertEquals(2, count("teaching_night_roll_call_rounds"));
        assertEquals(3, count("teaching_night_roll_call_members"));
    }

    @Test void independentWorkersCannotOpenTwoRoundsForTheSameClassAndDate() throws Exception {
        at("2026-11-30T13:00:00Z");
        var target = service.dueClasses().get(0);
        var go = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> { go.await(); open(target); return true; });
            var second = workers.submit(() -> { go.await(); open(target); return true; });
            go.countDown();
            assertTrue(first.get(5, TimeUnit.SECONDS));
            assertTrue(second.get(5, TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
        }
        assertEquals(1, count("teaching_night_roll_call_rounds"));
        assertEquals(1, count("teaching_night_roll_call_members"));
    }

    @Test void aFailedRosterRollsBackAndRecoveryStopsAtTheExactCutoff() {
        at("2026-11-30T14:29:59.999Z");
        var target = service.dueClasses().get(0);
        doThrow(new IllegalStateException("fixture failure")).when(reviews).clearExpired(anyLong(), anyString(), any());
        assertThrows(IllegalStateException.class, () -> open(target));
        assertEquals(0, count("teaching_night_roll_call_rounds"));
        assertEquals(0, count("teaching_night_roll_call_members"));
        at("2026-11-30T14:30:00Z");
        assertTrue(service.dueClasses().isEmpty());
        open(target);
        assertEquals(0, count("teaching_night_roll_call_rounds"));
        at("2026-12-01T16:30:00Z");
        assertTrue(service.dueClasses().isEmpty());
    }
}
