package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import com.campusai.security.TeachingRequestGate;
import com.campusai.teaching.ClassCheckInService.DeviceReviewChange;
import com.campusai.teaching.ClassCheckInService.DeviceReviewRow;
import com.campusai.teaching.CheckInRoundStore.Round;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class CheckInDeviceReviews {
    private static final String CLASSROOM_REVIEWS = "teaching_check_in_device_reviews";
    private static final String NIGHT_REVIEWS = "teaching_night_roll_call_device_reviews";
    private static final String RECEIPTS = "teaching_device_review_receipts";
    private static final String BROWSER_LOCKS = "teaching_check_in_review_browser_locks";
    static final String REVIEW_CHANGE = """
            COALESCE((SELECT CASE WHEN binding.device_digest=q.device_digest THEN 'KEEP' ELSE 'REPLACE' END
                FROM teaching_check_in_active_devices binding
                WHERE binding.school_id=s.school_id AND binding.student_id=q.student_id
                  AND binding.verified_user_id=q.requester_id), 'ACTIVATE')
            """;
    static final String APPROVED_REQUEST_BROWSER = """
            EXISTS(SELECT 1 FROM teaching_check_in_active_devices binding
               WHERE binding.school_id=r.school_id AND binding.student_id=q.student_id
                 AND binding.verified_user_id=q.requester_id AND binding.device_digest=q.device_digest)
            """;
    static RowMapper<DeviceReviewRow> reviewRow(Instant now) {
        return (row, index) -> new DeviceReviewRow(row.getString(1), row.getString(2), row.getString(3),
                DeviceReviewChange.valueOf(row.getString(4)), row.getString("student_id"),
                PendingDeviceReviews.deadline(row.getTimestamp("requested_at").toInstant(), row.getTimestamp("round_ends_at").toInstant()),
                now);
    }
    private static final String REVIEW_COLUMNS = "SELECT q.request_id,a.student_name,a.student_number," + REVIEW_CHANGE
            + ",q.student_id,q.requested_at,r.expires_at AS round_ends_at";
    private static final String WAITING_CLASSROOM = """
             FROM teaching_check_in_device_reviews q
             JOIN teaching_check_in_rounds r ON r.round_id=q.round_id
             JOIN teaching_attendance a ON a.lesson_id=r.lesson_id AND a.student_id=q.student_id AND a.status='UNKNOWN'
             JOIN teaching_students s ON s.id=q.student_id AND s.school_id=r.school_id AND s.user_id=q.requester_id
             JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id AND u.status=1
            """ + PendingDeviceReviews.ACTIVE_SESSION_JOIN;
    private static final String ROSTER = WAITING_CLASSROOM + " WHERE r.lesson_id=? AND r.school_id=? AND r.round_id=?"
            + PendingDeviceReviews.FRESH_REQUEST;
    private static final String ENROLLED = """
             AND EXISTS (SELECT 1 FROM teaching_attendance_scopes enrolled
                  WHERE enrolled.lesson_id=a.lesson_id AND enrolled.student_id=a.student_id
                    AND enrolled.school_id=s.school_id AND enrolled.withdrawn=FALSE)
            """;
    private final JdbcTemplate db;
    private final PendingDeviceReviews requests;
    private volatile boolean ready;
    private volatile boolean receiptSchema;
    private volatile boolean browserLockSchema;
    private volatile boolean nightReviewSchema;

    CheckInDeviceReviews(JdbcTemplate db) {
        this.db = db;
        requests = new PendingDeviceReviews(db, CLASSROOM_REVIEWS);
    }

    boolean available() {
        if (!ready) ready = DatabaseTables.hasColumn(db, "teaching_check_in_active_devices", "verified_user_id")
                && DatabaseTables.exists(db, CLASSROOM_REVIEWS);
        return ready;
    }

    static boolean classroomRequestsAvailable(JdbcTemplate db) {
        return DatabaseTables.hasColumn(db, CLASSROOM_REVIEWS, "round_id");
    }

    static Set<String> pendingClassroomStudents(JdbcTemplate db, long school, long teacher, String authority,
                                               TeachingService.Lesson lesson, Instant now) {
        var time = Timestamp.from(now);
        return Set.copyOf(db.queryForList("SELECT q.student_id" + WAITING_CLASSROOM + """
                 WHERE r.school_id=? AND r.lesson_id=? AND r.teacher_id=? AND r.authority=?
                   AND r.lesson_signature=? AND r.started_at<=? AND r.expires_at>?
                """ + PendingDeviceReviews.FRESH_REQUEST, String.class, school, lesson.id(), teacher, authority,
                ClassCheckInService.lessonSignature(lesson), time, time, PendingDeviceReviews.cutoff(now)));
    }

    void requireAvailable() {
        if (!available()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "签到设备核验正在更新，请稍后重试");
    }

    private boolean browserLocksReady() {
        if (!browserLockSchema) browserLockSchema = DatabaseTables.exists(db, BROWSER_LOCKS);
        return browserLockSchema;
    }

    private boolean nightReviewsReady() {
        if (!nightReviewSchema) nightReviewSchema = DatabaseTables.exists(db, NIGHT_REVIEWS);
        return nightReviewSchema;
    }

    // Submissions and approvals acquire this row before taking the student or round locks.
    boolean tryLockBrowser(String digest, Instant now) {
        if (digest == null || !browserLocksReady()) return false;
        var touched = Timestamp.from(now);
        try {
            db.update("""
                    INSERT INTO teaching_check_in_review_browser_locks (device_digest,touched_at)
                    VALUES(?,?) ON DUPLICATE KEY UPDATE touched_at=GREATEST(touched_at,?)
                    """, digest, touched, touched);
        } catch (BadSqlGrammarException failure) {
            String state = failure.getSQLException().getSQLState();
            if (!"42S02".equals(state) && !"42S22".equals(state)) throw failure;
            browserLockSchema = false;
            return false;
        }
        return true;
    }

    static void requireBrowserLock(boolean acquired) {
        if (!acquired) throw new BrowserLockUnavailable();
    }

    private static final class BrowserLockUnavailable extends ResponseStatusException {
        BrowserLockUnavailable() {
            super(HttpStatus.SERVICE_UNAVAILABLE, "设备核验暂不可用，请稍后重试或请老师现场登记");
        }

        @Override public HttpHeaders getHeaders() {
            var headers = new HttpHeaders();
            headers.set(TeachingRequestGate.ADMISSION_HEADER, "rejected");
            headers.setCacheControl(CacheControl.noStore());
            return headers;
        }
    }

    void dropOldBrowserLocks(Instant now) {
        if (!browserLocksReady()) return;
        db.update("DELETE FROM " + BROWSER_LOCKS + " WHERE touched_at<? LIMIT 1000",
                Timestamp.from(now.minus(Duration.ofDays(1))));
    }

    void requireNoOtherPendingStudent(String student, String digest, Instant now, boolean rostered) {
        if (hasOtherPendingStudent(student, digest, now, rostered))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "此浏览器已有其他学生等待核验，请使用本人浏览器");
    }

    boolean hasOtherPendingStudent(String student, String digest, Instant now, boolean rostered) {
        if (digest == null || !available()) return false;
        var time = Timestamp.from(now);
        var cutoff = PendingDeviceReviews.cutoff(now);
        boolean classroom = Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1" + WAITING_CLASSROOM + """
                 JOIN teaching_lessons l ON l.id=r.lesson_id AND l.school_id=r.school_id AND l.cancelled=FALSE
                 WHERE q.device_digest=? AND q.student_id<>? AND r.expires_at>? AND l.ends_at>?
                """ + PendingDeviceReviews.FRESH_REQUEST + (rostered ? ENROLLED : "") + ")",
                Boolean.class, digest, student, time, time, cutoff));
        return classroom || nightReviewsReady() && Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1" + NightRollCallDeviceReviews.WAITING_ROSTER
                        + " AND q.device_digest=? AND q.student_id<>? AND r.closes_at>?"
                        + PendingDeviceReviews.FRESH_REQUEST + ")", Boolean.class, digest, student, time, cutoff));
    }

    Set<String> reservedRounds(String student, String digest, List<String> rounds) {
        return available() ? requests.reservedRounds(student, digest, rounds) : Set.of();
    }

    void requireUnreserved(String round, String student, String digest) {
        if (available()) requests.requireUnreserved(round, student, digest);
    }

    record Request(String id, String studentId, long requesterId, String sessionId, String digest, String code, Instant requestedAt) {
        Instant expiresAt() {
            return requestedAt.plus(PendingDeviceReviews.REVIEW_WINDOW);
        }

        void requireFresh(Instant now) {
            if (!now.isBefore(expiresAt())) throw PendingDeviceReviews.expired();
        }
    }

    enum ReceiptScope { CLASSROOM, NIGHT }

    public record ApprovalReceipt(String requestId, String roundId, Instant recordedAt) {}

    private boolean receiptsReady() {
        if (!receiptSchema) receiptSchema = DatabaseTables.exists(db, RECEIPTS);
        return receiptSchema;
    }

    void recordApproval(long school, long reviewer, ReceiptScope scope, String context, String round,
                        Request pending, Instant recordedAt) {
        if (!receiptsReady()) return;
        db.update("""
                INSERT INTO teaching_device_review_receipts
                    (request_id, school_id, reviewer_id, review_scope, context_id, round_id, recorded_at)
                VALUES(?,?,?,?,?,?,?)
                """, pending.id(), school, reviewer, scope.name(), context, round, Timestamp.from(recordedAt));
    }

    ApprovalReceipt approvalReceipt(long school, long reviewer, ReceiptScope scope, String context, String requestId) {
        if (!receiptsReady())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "设备核验回执暂不可用");
        return db.query("""
                SELECT request_id, round_id, recorded_at FROM teaching_device_review_receipts
                WHERE request_id=? AND school_id=? AND reviewer_id=? AND review_scope=? AND context_id=?
                """, (row, index) -> new ApprovalReceipt(row.getString(1), row.getString(2), row.getTimestamp(3).toInstant()),
                requestId, school, reviewer, scope.name(), context)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "暂未读到本次核验回执"));
    }

    boolean admitted(Round round, String studentId, long user, String digest) {
        return admitted(round.school(), studentId, user, digest);
    }

    boolean admitted(long school, String studentId, long user, String digest) {
        requireAvailable();
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM teaching_check_in_active_devices
                  WHERE school_id=? AND student_id=? AND verified_user_id=? AND device_digest=?)
                """, Boolean.class, school, studentId, user, digest));
    }

    /** A binding writer calls this while holding the student row, inside its existing transaction. */
    public static void retireStudentAuthorization(JdbcTemplate db, long school, String studentId) {
        if (DatabaseTables.hasColumn(db, "teaching_check_in_active_devices", "verified_user_id")) {
            db.update("UPDATE teaching_check_in_active_devices SET verified_user_id=NULL WHERE school_id=? AND student_id=?",
                    school, studentId);
        }
        if (DatabaseTables.exists(db, CLASSROOM_REVIEWS)) {
            db.update("DELETE FROM " + CLASSROOM_REVIEWS + " WHERE student_id=?", studentId);
        }
        if (DatabaseTables.exists(db, NIGHT_REVIEWS)) {
            db.update("DELETE FROM " + NIGHT_REVIEWS + " WHERE student_id=?", studentId);
        }
    }

    PendingDeviceReviews.Code request(Round round, String studentId, long user, String session, String digest, Instant now) {
        var pending = requests.request(round.id(), studentId, user, session, digest, now);
        return PendingDeviceReviews.codeForRound(pending.code(), pending.requestedAt(), round.expiresAt());
    }

    PendingDeviceReviews.StudentReview ownReview(Round round, String studentId, long user, String session, String digest, Instant now) {
        if (session == null || digest == null || !available()) return null;
        return db.query("SELECT q.review_code,q.requested_at," + APPROVED_REQUEST_BROWSER + """
                 FROM teaching_check_in_device_reviews q JOIN teaching_check_in_rounds r ON r.round_id=q.round_id
                  WHERE q.round_id=? AND q.student_id=? AND q.requester_id=? AND q.session_id=?
                    AND q.device_digest=? AND q.requested_at>?
                """, (row, index) -> PendingDeviceReviews.studentReview(
                row.getString(1), row.getTimestamp(2).toInstant(), round.expiresAt(), row.getBoolean(3)),
                round.id(), studentId, user, session, digest, PendingDeviceReviews.cutoff(now))
                .stream().findFirst().orElse(null);
    }

    Request pending(Round round, String id) {
        requireAvailable();
        return requests.pending(round.id(), id);
    }

    int count(Round round, boolean rostered, Instant now) {
        if (!available()) return 0;
        return db.queryForObject("SELECT COUNT(*)" + ROSTER + (rostered ? ENROLLED : ""), Integer.class,
                round.lessonId(), round.school(), round.id(), PendingDeviceReviews.cutoff(now));
    }

    List<String> currentRequestIds(Round round, boolean rostered, Instant now) {
        if (!available()) return List.of();
        return db.queryForList("SELECT q.request_id" + ROSTER + (rostered ? ENROLLED : "") + " ORDER BY q.request_id",
                String.class, round.lessonId(), round.school(), round.id(), PendingDeviceReviews.cutoff(now));
    }

    List<ClassCheckInService.DeviceReviewRow> visible(Round round, boolean rostered, Instant now) {
        requireAvailable();
        return db.query(REVIEW_COLUMNS + ROSTER + (rostered ? ENROLLED : "")
                + " ORDER BY a.student_number,q.student_id", reviewRow(now),
                round.lessonId(), round.school(), round.id(), PendingDeviceReviews.cutoff(now));
    }

    ClassCheckInService.DeviceReviewRow match(Round round, long teacher, String code, String requestId,
                                             boolean rostered, Instant now) {
        requireAvailable();
        var matches = db.query(REVIEW_COLUMNS + ROSTER + (rostered ? ENROLLED : "")
                + " AND q.review_code=? AND q.requester_id<>? AND (? IS NULL OR q.request_id=?) LIMIT 2", reviewRow(now),
                round.lessonId(), round.school(), round.id(), PendingDeviceReviews.cutoff(now), code, teacher, requestId, requestId);
        return requireSingleMatch(matches, requestId);
    }

    static ClassCheckInService.DeviceReviewRow requireSingleMatch(List<ClassCheckInService.DeviceReviewRow> matches, String requestId) {
        if (matches.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, requestId == null
                    ? "本轮没有找到这组核验码，请核对学生页面上的有效核验码"
                    : "这位学生的核验码未匹配。请核对手机上的码，或返回名单重新选择");
        if (matches.size() > 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "本轮有相同核验码，请按姓名选择学生后再确认");
        return matches.get(0);
    }

    void requireReviewChange(long school, Request pending, DeviceReviewChange expected) {
        requireAvailable();
        // Call under the student lock. Approval and student relinking use that same lock.
        var bound = db.queryForList("""
                SELECT device_digest FROM teaching_check_in_active_devices
                WHERE school_id=? AND student_id=? AND verified_user_id=?
                """, String.class, school, pending.studentId(), pending.requesterId());
        DeviceReviewChange current = bound.isEmpty() ? DeviceReviewChange.ACTIVATE
                : pending.digest().equals(bound.get(0)) ? DeviceReviewChange.KEEP : DeviceReviewChange.REPLACE;
        if (expected == null && current == DeviceReviewChange.REPLACE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该学生已有已核验浏览器，请刷新页面并确认更换");
        }
        if (expected != null && expected != current) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "浏览器绑定已变化，请重新匹配核验码后确认");
        }
    }

    void approve(Round round, Request pending, long teacher, Instant now) {
        activate(round.school(), pending, teacher, now);
        db.update("DELETE FROM teaching_check_in_device_reviews WHERE request_id=?", pending.id());
    }

    void activate(long school, Request pending, long teacher, Instant now) {
        // Both approval paths hold the student row and re-read the request under that lock.
        // Retire older requests for different browsers in the same transaction as activation.
        boolean existing = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM teaching_check_in_active_devices WHERE school_id=? AND student_id=?)
                """, Boolean.class, school, pending.studentId()));
        var verifiedAt = Timestamp.from(now);
        try {
            if (existing) {
                db.update("""
                        UPDATE teaching_check_in_active_devices SET device_digest=?,verified_by=?,verified_at=?,verified_user_id=?
                        WHERE school_id=? AND student_id=?
                        """, pending.digest(), teacher, verifiedAt, pending.requesterId(), school, pending.studentId());
            } else {
                db.update("""
                        INSERT INTO teaching_check_in_active_devices
                            (school_id,student_id,device_digest,verified_by,verified_at,verified_user_id)
                        VALUES(?,?,?,?,?,?)
                        """, school, pending.studentId(), pending.digest(), teacher, verifiedAt, pending.requesterId());
            }
        } catch (DuplicateKeyException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, TeachingService.CHECK_IN_DEVICE_CONFLICT);
        }
        clearOtherBrowsers(CLASSROOM_REVIEWS, pending);
        if (nightReviewsReady()) clearOtherBrowsers(NIGHT_REVIEWS, pending);
    }

    private void clearOtherBrowsers(String table, Request approved) {
        db.update("DELETE FROM " + table + " WHERE student_id=? AND device_digest<>?",
                approved.studentId(), approved.digest());
    }
}
