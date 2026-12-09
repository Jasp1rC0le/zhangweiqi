package com.campusai.teaching;

import com.campusai.teaching.CheckInDeviceReviews.Request;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

final class PendingDeviceReviews {
    static final Duration REVIEW_WINDOW = Duration.ofMinutes(5);
    static final String FRESH_REQUEST = " AND q.requested_at>?";
    private static final SecureRandom CODES = new SecureRandom();
    private static final String LIVE_SESSION = """
            review_session.revoked_at IS NULL AND review_session.expires_at>NOW()
            """;
    static final String ACTIVE_SESSION_JOIN = """
             JOIN auth_sessions review_session ON review_session.id=q.session_id
               AND review_session.user_id=q.requester_id AND
            """ + LIVE_SESSION;

    private final JdbcTemplate db;
    private final String table;

    record Code(String value, Instant expiresAt) {}
    record StudentReview(String code, Instant expiresAt, boolean complete) {}

    static Code codeForRound(String value, Instant requestedAt, Instant roundEndsAt) {
        if (value == null || requestedAt == null) return null;
        return new Code(value, deadline(requestedAt, roundEndsAt));
    }

    static Instant deadline(Instant requestedAt, Instant roundEndsAt) {
        Instant expiry = requestedAt.plus(REVIEW_WINDOW);
        return expiry.isBefore(roundEndsAt) ? expiry : roundEndsAt;
    }

    static StudentReview studentReview(String value, Instant requestedAt, Instant roundEndsAt, boolean browserApproved) {
        Code pending = codeForRound(value, requestedAt, roundEndsAt);
        if (pending == null) return null;
        return browserApproved ? new StudentReview(null, null, true)
                : new StudentReview(pending.value(), pending.expiresAt(), false);
    }

    PendingDeviceReviews(JdbcTemplate db, String table) {
        this.db = db;
        this.table = table;
    }

    // Both callers hold the student and round locks and have verified the submitted check-in proof.
    Request request(String round, String student, long user, String session, String digest, Instant now) {
        Request pending = find("student_id", round, student);
        if (pending != null) {
            if (pending.requesterId() != user) throw changed();
            if (now.isBefore(pending.expiresAt())) {
                if (pending.digest().equals(digest)) {
                    if (pending.sessionId().equals(session)) return pending;
                } else if (sessionActive(pending)) {
                    throw otherBrowser();
                }
            }
        }
        requireUnreserved(round, student, digest);
        // Allocate while the previous code is still reserved, then replace the entire request identity.
        String code = unusedCode(round);
        String id = UUID.randomUUID().toString();
        var requestedAt = Timestamp.from(now.truncatedTo(ChronoUnit.MICROS));
        try {
            if (pending == null) {
                db.update("INSERT INTO " + table + """
                         (round_id,student_id,request_id,requester_id,session_id,device_digest,review_code,requested_at)
                         VALUES(?,?,?,?,?,?,?,?)
                        """, round, student, id, user, session, digest, code, requestedAt);
            } else if (db.update("UPDATE " + table + """
                         SET request_id=?,session_id=?,device_digest=?,review_code=?,requested_at=?
                         WHERE round_id=? AND student_id=? AND request_id=? AND requester_id=?
                        """, id, session, digest, code, requestedAt, round, student, pending.id(), user) != 1) {
                throw changed();
            }
        } catch (DuplicateKeyException conflict) {
            throw changed();
        }
        return new Request(id, student, user, session, digest, code, requestedAt.toInstant());
    }

    Request pending(String round, String id) {
        return find("request_id", round, id);
    }

    void requireUnreserved(String round, String student, String digest) {
        if (!reservedRounds(student, digest, List.of(round)).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此浏览器已用于本轮另一位学生的核验，请使用本人设备");
        }
    }

    // The (round_id, device_digest) reservation remains in place even after its code expires.
    Set<String> reservedRounds(String student, String digest, List<String> rounds) {
        if (digest == null || rounds.isEmpty()) return Set.of();
        var args = new ArrayList<Object>(List.of(digest, student));
        args.addAll(rounds);
        String placeholders = String.join(",", Collections.nCopies(rounds.size(), "?"));
        return Set.copyOf(db.queryForList("SELECT round_id FROM " + table
                        + " WHERE device_digest=? AND student_id<>? AND round_id IN (" + placeholders + ")",
                String.class, args.toArray()));
    }

    private Request find(String column, String round, String value) {
        return db.query("SELECT request_id,student_id,requester_id,session_id,device_digest,review_code,requested_at FROM " + table
                        + " WHERE round_id=? AND " + column + "=?",
                (row, index) -> new Request(row.getString(1), row.getString(2), row.getLong(3), row.getString(4),
                        row.getString(5), row.getString(6), row.getTimestamp(7).toInstant()), round, value).stream().findFirst().orElse(null);
    }

    static Timestamp cutoff(Instant now) {
        return Timestamp.from(now.minus(REVIEW_WINDOW));
    }

    static ResponseStatusException expired() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "设备核验码已过期，请在校内重新打卡获取新码");
    }

    private boolean sessionActive(Request pending) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM auth_sessions review_session
                  WHERE review_session.id=? AND review_session.user_id=? AND
                """ + LIVE_SESSION + ")", Boolean.class, pending.sessionId(), pending.requesterId()));
    }

    private String unusedCode(String round) {
        for (int attempt = 0; attempt < 16; attempt++) {
            String code = String.format(Locale.ROOT, "%06d", CODES.nextInt(1_000_000));
            if (!Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table
                    + " WHERE round_id=? AND review_code=?)", Boolean.class, round, code))) return code;
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "暂时无法生成核验码，请重新签到");
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "本轮核验状态已变化，请重新签到");
    }

    private static ResponseStatusException otherBrowser() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "本轮已有浏览器等待核验。换机后可在账户设置退出其他会话，再回来重新签到") {
            @Override public HttpHeaders getHeaders() {
                HttpHeaders headers = new HttpHeaders();
                headers.set("X-Campthink-Check-In-Recovery", "end-other-sessions");
                headers.setCacheControl(CacheControl.noStore());
                return headers;
            }
        };
    }
}
