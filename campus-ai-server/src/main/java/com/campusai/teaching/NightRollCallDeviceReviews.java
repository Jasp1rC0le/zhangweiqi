package com.campusai.teaching;

import com.campusai.teaching.CheckInDeviceReviews.Request;
import com.campusai.teaching.ClassCheckInService.DeviceReviewRow;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import static com.campusai.teaching.CheckInDeviceReviews.REVIEW_CHANGE;
import static com.campusai.teaching.CheckInDeviceReviews.requireSingleMatch;
import static com.campusai.teaching.CheckInDeviceReviews.reviewRow;

@Component
final class NightRollCallDeviceReviews {
    static final String WAITING_ROSTER = """
             FROM teaching_night_roll_call_device_reviews q
             JOIN teaching_night_roll_call_members m ON m.round_id=q.round_id AND m.student_id=q.student_id
             JOIN teaching_night_roll_call_rounds r ON r.id=q.round_id
             JOIN teaching_students s ON s.id=q.student_id AND s.school_id=r.school_id AND s.user_id=q.requester_id
             JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id AND u.status=1
            """ + PendingDeviceReviews.ACTIVE_SESSION_JOIN + """
             WHERE m.checked_at IS NULL AND NOT EXISTS (
                 SELECT 1 FROM teaching_day_leave_applications d
                 WHERE d.school_id=r.school_id AND d.student_id=q.student_id AND d.request_kind='LEAVE'
                   AND d.status='APPROVED' AND d.from_date<=r.night_date AND d.to_date>=r.night_date)
            """;
    private static final String SCOPED = WAITING_ROSTER + " AND q.round_id=? AND r.school_id=?"
            + PendingDeviceReviews.FRESH_REQUEST;
    private static final String TABLE = "teaching_night_roll_call_device_reviews";
    private static final String REVIEW_COLUMNS = "SELECT q.request_id,s.name,s.student_number," + REVIEW_CHANGE
            + ",q.student_id,q.requested_at,r.closes_at AS round_ends_at";
    private final JdbcTemplate db;
    private final PendingDeviceReviews requests;

    NightRollCallDeviceReviews(JdbcTemplate db) {
        this.db = db;
        requests = new PendingDeviceReviews(db, TABLE);
    }

    Request request(String round, String student, long user, String session, String digest, Instant now) {
        return requests.request(round, student, user, session, digest, now);
    }

    Request pending(String round, String id) {
        return requests.pending(round, id);
    }

    Set<String> reservedRounds(String student, String digest, List<String> rounds) {
        return requests.reservedRounds(student, digest, rounds);
    }

    int count(String round, long school, Instant now) {
        return db.queryForObject("SELECT COUNT(*)" + SCOPED, Integer.class, round, school, PendingDeviceReviews.cutoff(now));
    }

    List<DeviceReviewRow> visible(String round, long school, long reviewer, Instant now) {
        return db.query(REVIEW_COLUMNS + SCOPED + " AND q.requester_id<>? ORDER BY s.student_number,s.id",
                reviewRow(now), round, school, PendingDeviceReviews.cutoff(now), reviewer);
    }

    DeviceReviewRow match(String round, long school, long reviewer, String code, String requestId, Instant now) {
        var matches = db.query(REVIEW_COLUMNS + SCOPED
                        + " AND q.requester_id<>? AND q.review_code=? AND (? IS NULL OR q.request_id=?) LIMIT 2",
                reviewRow(now), round, school, PendingDeviceReviews.cutoff(now), reviewer, code, requestId, requestId);
        return requireSingleMatch(matches, requestId);
    }

    void clear(String round, String student) {
        db.update("DELETE FROM " + TABLE + " WHERE round_id=? AND student_id=?", round, student);
    }

    void clearExpired(long school, String classId, Instant now) {
        db.update("DELETE q FROM " + TABLE + " q JOIN teaching_night_roll_call_rounds r ON r.id=q.round_id"
                + " WHERE r.school_id=? AND r.class_id=? AND r.closes_at<=?", school, classId, Timestamp.from(now));
    }
}
