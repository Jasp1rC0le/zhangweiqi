package com.campusai.teaching;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PendingDeviceReviewsTest {
    private static final String ROUND = "round";
    private static final String STUDENT = "student";
    private static final long USER = 12;

    private JdbcTemplate db;
    private PendingDeviceReviews reviews;

    @BeforeEach void setUp() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        reviews = new PendingDeviceReviews(db, "pending_reviews");
        db.execute("""
                CREATE TABLE auth_sessions(id VARCHAR(36) PRIMARY KEY, user_id BIGINT,
                    expires_at TIMESTAMP, revoked_at TIMESTAMP)
                """);
        db.execute("""
                CREATE TABLE pending_reviews(round_id VARCHAR(36), student_id VARCHAR(36),
                    request_id VARCHAR(36) UNIQUE, requester_id BIGINT, session_id VARCHAR(36),
                    device_digest VARCHAR(64), review_code VARCHAR(6), requested_at TIMESTAMP,
                    PRIMARY KEY(round_id,student_id), UNIQUE(round_id,device_digest), UNIQUE(round_id,review_code))
                """);
        for (String session : new String[]{"old", "new"}) {
            db.update("INSERT INTO auth_sessions VALUES(?,?,DATEADD('DAY',1,NOW()),NULL)", session, USER);
        }
    }

    @Test void activeOtherBrowserNeedsSessionRecoveryAndSameSessionCanRetry() {
        String code = request("old", "original");
        String id = currentId();
        assertThat(request("old", "original")).isEqualTo(code);
        assertThat(currentId()).isEqualTo(id);

        var conflict = assertThrows(ResponseStatusException.class, () -> request("new", "replacement"));
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getHeaders().getFirst("X-Campthink-Check-In-Recovery")).isEqualTo("end-other-sessions");
        assertThat(reviews.pending(ROUND,id).code()).isEqualTo(code);
        assertThrows(ResponseStatusException.class,
                () -> reviews.request(ROUND, "another-student", 13, "another-session", "original", Instant.now()));
        assertThat(activeRequests()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"revoked_at=NOW()", "expires_at=DATEADD('SECOND',-1,NOW())"})
    void retiredSessionsLeaveTheReviewQueueAndPermitFreshProof(String retired) {
        String oldCode = request("old", "original");
        String oldId = currentId();
        db.update("UPDATE auth_sessions SET " + retired + " WHERE id='old'");
        assertThat(activeRequests()).isZero();
        String newCode = request("new", "replacement");
        String newId = currentId();
        assertThat(newCode).matches("[0-9]{6}").isNotEqualTo(oldCode);
        assertThat(newId).isNotEqualTo(oldId);
        assertThat(reviews.pending(ROUND, oldId)).isNull();
        assertThat(reviews.pending(ROUND, newId).digest()).isEqualTo("replacement");
        assertThat(activeRequests()).isEqualTo(1);
    }

    @Test void signingBackInOnTheSameBrowserReplacesThePreviousRequest() {
        String original = request("old", "original");
        String previousId = currentId();
        String next = request("new", "original");
        assertThat(next).isNotEqualTo(original);
        assertThat(reviews.pending(ROUND, previousId)).isNull();
        assertThat(reviews.pending(ROUND, currentId()).sessionId()).isEqualTo("new");
        assertThat(request("new", "original")).isEqualTo(next);
    }

    @Test void reviewExpiresOnItsOriginalDeadlineAndAFreshSubmissionReplacesIt() {
        Instant now = Instant.parse("2026-11-27T12:00:00Z");
        var original = reviews.request(ROUND, STUDENT, USER, "old", "original", now);
        String initialId = currentId();
        var initial = reviews.pending(ROUND, initialId);
        Instant expires = now.plus(PendingDeviceReviews.REVIEW_WINDOW);
        initial.requireFresh(expires.minusNanos(1));
        assertThrows(ResponseStatusException.class, () -> initial.requireFresh(expires));
        assertThat(reviews.request(ROUND, STUDENT, USER, "old", "original", expires.minusSeconds(1))).isEqualTo(original);
        assertThat(reviews.pending(ROUND, initialId).expiresAt()).isEqualTo(expires);

        var next = reviews.request(ROUND, STUDENT, USER, "old", "original", expires);
        assertThat(next.code()).isNotEqualTo(original.code());
        assertThat(reviews.pending(ROUND, initialId)).isNull();
        assertThat(reviews.pending(ROUND, currentId()).expiresAt()).isEqualTo(expires.plus(PendingDeviceReviews.REVIEW_WINDOW));
    }

    @Test void aPublishedCodeEndsAtTheEarlierOfItsOwnDeadlineAndRoundClose() {
        Instant requestedAt = Instant.parse("2026-11-28T12:20:00Z");
        String value = "001234";
        var laterRound = PendingDeviceReviews.codeForRound(value, requestedAt, requestedAt.plusSeconds(900));
        assertThat(laterRound.value()).isEqualTo(value);
        assertThat(laterRound.expiresAt()).isEqualTo(requestedAt.plusSeconds(300));
        Instant earlyClose = requestedAt.plusSeconds(54);
        assertThat(PendingDeviceReviews.codeForRound(value, requestedAt, earlyClose).expiresAt()).isEqualTo(earlyClose);
        assertThat(PendingDeviceReviews.codeForRound(null, null, earlyClose)).isNull();
    }

    private String request(String session, String browser) {
        return reviews.request(ROUND, STUDENT, USER, session, browser, Instant.now()).code();
    }

    private String currentId() {
        return db.queryForObject("SELECT request_id FROM pending_reviews WHERE round_id=? AND student_id=?", String.class, ROUND, STUDENT);
    }

    private int activeRequests() {
        return db.queryForObject("SELECT COUNT(*) FROM pending_reviews q " + PendingDeviceReviews.ACTIVE_SESSION_JOIN, Integer.class);
    }
}
