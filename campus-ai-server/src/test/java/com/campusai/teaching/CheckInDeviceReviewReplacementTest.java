package com.campusai.teaching;

import com.campusai.teaching.ClassCheckInService.DeviceReviewChange;
import com.campusai.teaching.CheckInDeviceReviews.ReceiptScope;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CheckInDeviceReviewReplacementTest {
    private static final String CLASSROOM = "teaching_check_in_device_reviews";
    private static final String NIGHT = "teaching_night_roll_call_device_reviews";
    private static final Instant NOW = Instant.parse("2026-11-27T11:00:00Z");
    private final CheckInDeviceReviews.Request approved = new CheckInDeviceReviews.Request(
            "selected-review", "student-a", 12, "session", "new-browser", "654321", NOW);
    private JdbcTemplate db;
    private TransactionTemplate transaction;
    private CheckInDeviceReviews reviews;

    @BeforeEach void setUp() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        reviews = new CheckInDeviceReviews(db);
        db.execute("""
                CREATE TABLE teaching_check_in_active_devices (
                    school_id BIGINT, student_id VARCHAR(36), device_digest VARCHAR(64),
                    verified_by BIGINT, verified_at TIMESTAMP, verified_user_id BIGINT,
                    PRIMARY KEY (school_id, student_id)
                )
                """);
        db.update("INSERT INTO teaching_check_in_active_devices VALUES(1,'student-a','old-browser',11,CURRENT_TIMESTAMP,12)");
        seedReviews(CLASSROOM);
    }

    @Test void keepsOtherStudentsAndOtherRoundsOnTheApprovedBrowser() {
        seedReviews(NIGHT);
        transaction.executeWithoutResult(status -> reviews.activate(1, approved, 11, NOW));
        assertEquals("new-browser", activeBrowser());
        assertEquals(List.of("new-ticket", "other-student"), tickets(CLASSROOM));
        assertEquals(List.of("new-ticket", "other-student"), tickets(NIGHT));
    }

    @Test void aRolledBackApprovalKeepsThePreviousBindingAndBothQueues() {
        seedReviews(NIGHT);
        transaction.executeWithoutResult(status -> {
            reviews.activate(1, approved, 11, NOW);
            status.setRollbackOnly();
        });
        assertEquals("old-browser", activeBrowser());
        assertEquals(List.of("new-ticket", "old-ticket", "other-student"), tickets(CLASSROOM));
        assertEquals(List.of("new-ticket", "old-ticket", "other-student"), tickets(NIGHT));
    }

    @Test void classroomApprovalWorksBeforeTheOptionalNightTablesExist() {
        transaction.executeWithoutResult(status -> reviews.activate(1, approved, 11, NOW));
        assertEquals("new-browser", activeBrowser());
        assertEquals(List.of("new-ticket", "other-student"), tickets(CLASSROOM));
    }

    @Test void anActiveBrowserConflictDoesNotUpdateAnotherStudentsBindingOrQueue() {
        db.execute("CREATE UNIQUE INDEX unique_browser_per_school ON teaching_check_in_active_devices(school_id, device_digest)");
        db.update("INSERT INTO teaching_check_in_active_devices VALUES(1,'student-b','new-browser',11,CURRENT_TIMESTAMP,21)");
        var conflict = assertThrows(ResponseStatusException.class,
                () -> transaction.executeWithoutResult(status -> reviews.activate(1, approved, 11, NOW)));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals("old-browser", activeBrowser());
        assertEquals(21L, db.queryForObject("SELECT verified_user_id FROM teaching_check_in_active_devices WHERE student_id='student-b'", Long.class));
        assertEquals(List.of("new-ticket", "old-ticket", "other-student"), tickets(CLASSROOM));
    }

    @Test void replacementNeedsAnExplicitDecisionAndTheCurrentBindingMustMatch() {
        var missing = assertThrows(ResponseStatusException.class, () -> reviews.requireReviewChange(1, approved, null));
        assertEquals(HttpStatus.CONFLICT, missing.getStatusCode());
        var stale = assertThrows(ResponseStatusException.class,
                () -> reviews.requireReviewChange(1, approved, DeviceReviewChange.ACTIVATE));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertDoesNotThrow(() -> reviews.requireReviewChange(1, approved, DeviceReviewChange.REPLACE));
        assertEquals("old-browser", activeBrowser());
        transaction.executeWithoutResult(status -> reviews.activate(1, approved, 11, NOW));
        assertDoesNotThrow(() -> reviews.requireReviewChange(1, approved, DeviceReviewChange.KEEP));
        assertThrows(ResponseStatusException.class, () -> reviews.requireReviewChange(1, approved, DeviceReviewChange.REPLACE));
    }

    @Test void approvalReceiptCommitsWithTheBindingAndIsPrivateToTheReviewerAndContext() {
        db.execute("""
                CREATE TABLE teaching_device_review_receipts (
                    request_id VARCHAR(36) PRIMARY KEY, school_id BIGINT, reviewer_id BIGINT,
                    review_scope VARCHAR(10), context_id VARCHAR(36), round_id VARCHAR(36), recorded_at TIMESTAMP(6)
                )
                """);
        transaction.executeWithoutResult(status -> {
            reviews.activate(1, approved, 11, NOW);
            reviews.recordApproval(1, 11, ReceiptScope.CLASSROOM, "lesson-a", "round-a", approved, NOW);
            status.setRollbackOnly();
        });
        assertEquals("old-browser", activeBrowser());
        assertMissingReceipt(1, 11, ReceiptScope.CLASSROOM, "lesson-a");
        transaction.executeWithoutResult(status -> {
            reviews.activate(1, approved, 11, NOW);
            reviews.recordApproval(1, 11, ReceiptScope.CLASSROOM, "lesson-a", "round-a", approved, NOW);
        });
        assertEquals(new CheckInDeviceReviews.ApprovalReceipt(approved.id(), "round-a", NOW),
                reviews.approvalReceipt(1, 11, ReceiptScope.CLASSROOM, "lesson-a", approved.id()));
        assertMissingReceipt(1, 15, ReceiptScope.CLASSROOM, "lesson-a");
        assertMissingReceipt(2, 11, ReceiptScope.CLASSROOM, "lesson-a");
        assertMissingReceipt(1, 11, ReceiptScope.NIGHT, "lesson-a");
        assertMissingReceipt(1, 11, ReceiptScope.CLASSROOM, "lesson-b");
    }

    private void assertMissingReceipt(long school, long reviewer, ReceiptScope scope, String context) {
        var missing = assertThrows(ResponseStatusException.class,
                () -> reviews.approvalReceipt(school, reviewer, scope, context, approved.id()));
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
    }

    private void seedReviews(String table) {
        db.execute("CREATE TABLE " + table + " (request_id VARCHAR(36) PRIMARY KEY, student_id VARCHAR(36), device_digest VARCHAR(64))");
        db.update("INSERT INTO " + table + " VALUES ('old-ticket','student-a','old-browser'),"
                + "('new-ticket','student-a','new-browser'),('other-student','student-b','student-b-browser')");
    }

    private String activeBrowser() {
        return db.queryForObject("SELECT device_digest FROM teaching_check_in_active_devices WHERE school_id=1 AND student_id='student-a'", String.class);
    }

    private List<String> tickets(String table) {
        return db.queryForList("SELECT request_id FROM " + table + " ORDER BY request_id", String.class);
    }
}
