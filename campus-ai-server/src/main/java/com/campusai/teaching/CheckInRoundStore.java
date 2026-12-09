package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import com.campusai.teaching.ClassCheckInService.Method;
import com.campusai.teaching.ClassCheckInService.Position;
import com.campusai.teaching.ClassCheckInService.RoundReceipt;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Short-lived credentials and aggregate results. Request authorization and the lesson write lock belong to TeachingService. */
@Component
class CheckInRoundStore {
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String SELECT = """
            SELECT r.lesson_id,r.round_id,r.school_id,r.teacher_id,r.authority,r.lesson_signature,
              r.method,r.started_at,r.expires_at,r.proof FROM teaching_check_in_rounds r
            """;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final SecretKeySpec key;
    private volatile boolean receiptsReady;
    private volatile boolean receiptLocationReady;

    CheckInRoundStore(JdbcTemplate db, ObjectMapper json, @Value("${app.jwt.secret}") String secret) {
        this.db = db;
        this.json = json;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            key = new SecretKeySpec(mac.doFinal("campthink/check-in/round-proof/v1".getBytes(StandardCharsets.US_ASCII)), "AES");
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Unable to initialize classroom check-in storage", failure);
        }
    }

    record Round(String lessonId, String id, long school, long teacher, String authority, String lessonSignature,
                 Method method, Instant startedAt, Instant expiresAt, byte[] sealedProof) {}

    record Proof(byte[] qrKey, String password, Position center, byte[] patternHash, List<Integer> pattern,
                 Integer locationRadiusMeters, Boolean qrConfirmationRequired) {
        Proof {
            if (pattern != null) pattern = List.copyOf(pattern);
        }

        boolean needsQrConfirmation() {
            return Boolean.TRUE.equals(qrConfirmationRequired);
        }
    }

    Round find(long school, String lessonId, boolean forUpdate) {
        return db.query(SELECT + "WHERE r.school_id=? AND r.lesson_id=?" + (forUpdate ? " FOR UPDATE" : ""),
                this::row, school, lessonId)
                .stream().findFirst().orElse(null);
    }

    Map<String, Round> openForStudent(long user, Instant now) {
        var found = db.query(SELECT + """
                JOIN teaching_attendance a ON a.lesson_id=r.lesson_id
                JOIN teaching_students s ON s.school_id=r.school_id AND s.id=a.student_id
                JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id AND u.status=1
                WHERE u.id=? AND r.expires_at>? AND r.started_at<=?
                """, this::row, user, Timestamp.from(now), Timestamp.from(now));
        Map<String, Round> byLesson = new LinkedHashMap<>();
        found.forEach(round -> byLesson.put(round.lessonId(), round));
        return byLesson;
    }

    void store(Round round, Proof proof) {
        byte[] sealed = seal(round, proof);
        boolean withReceipts = receiptsReady();
        closeLessonRound(db, round.school(), round.lessonId(), round.startedAt(), withReceipts);
        db.update("""
                INSERT INTO teaching_check_in_rounds
                    (lesson_id,round_id,school_id,teacher_id,authority,lesson_signature,method,started_at,expires_at,proof)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """, round.lessonId(), round.id(), round.school(), round.teacher(), round.authority(), round.lessonSignature(),
                round.method().name(), Timestamp.from(round.startedAt()), Timestamp.from(round.expiresAt()), sealed);
        if (withReceipts) {
            var properties = List.of(round.id(), round.lessonId(), round.school(), round.teacher(),
                    round.lessonSignature(), round.method().name(), Timestamp.from(round.expiresAt()));
            if (receiptLocationReady()) {
                var arguments = new ArrayList<Object>(properties);
                arguments.add(proof.center() != null);
                db.update("""
                        INSERT INTO teaching_check_in_round_results
                            (round_id,lesson_id,school_id,teacher_id,lesson_signature,method,expires_at,location_required)
                        VALUES (?,?,?,?,?,?,?,?)
                        """, arguments.toArray());
            } else {
                db.update("""
                        INSERT INTO teaching_check_in_round_results
                            (round_id,lesson_id,school_id,teacher_id,lesson_signature,method,expires_at)
                        VALUES (?,?,?,?,?,?,?)
                        """, properties.toArray());
            }
        }
    }

    static void closeCompletedLessonRound(JdbcTemplate db, long school, String lessonId, Instant closedAt) {
        if (!DatabaseTables.exists(db, "teaching_check_in_rounds")) return;
        closeLessonRound(db, school, lessonId, closedAt, DatabaseTables.exists(db, "teaching_check_in_round_results"));
    }

    /** Roster changes already hold the lesson locks. Only check affected lessons with a round. */
    static void closeRoundsAfterWithdrawal(JdbcTemplate db, long school, List<String> lessonIds, Instant now) {
        if (lessonIds.isEmpty() || !DatabaseTables.exists(db, "teaching_check_in_rounds")) return;
        var parameters = new ArrayList<Object>(List.of(school));
        parameters.addAll(lessonIds);
        String placeholders = String.join(",", Collections.nCopies(lessonIds.size(), "?"));
        var opened = db.queryForList("SELECT lesson_id FROM teaching_check_in_rounds WHERE school_id=? AND lesson_id IN ("
                + placeholders + ")", String.class, parameters.toArray());
        for (String lessonId : opened) closeIfNoPending(db, school, lessonId, true, now);
    }

    /** With the lesson locked, settle the round once every active roster member has a result. */
    static void closeIfNoPending(JdbcTemplate db, long school, String lessonId, boolean rostered, Instant now) {
        String roster = rostered ? """
                AND EXISTS (SELECT 1 FROM teaching_attendance_scopes s
                    WHERE s.lesson_id=a.lesson_id AND s.student_id=a.student_id AND s.school_id=? AND s.withdrawn=FALSE)
                """ : "";
        Object[] parameters = rostered ? new Object[]{lessonId, school} : new Object[]{lessonId};
        if (Boolean.FALSE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM teaching_attendance a
                    WHERE a.lesson_id=? AND a.status='UNKNOWN'
                """ + roster + ")", Boolean.class, parameters))) {
            closeCompletedLessonRound(db, school, lessonId, now);
        }
    }

    /** The caller holds the lesson lock. Preserve the receipt before discarding transient proof. */
    private static void closeLessonRound(JdbcTemplate db, long school, String lessonId, Instant closedAt, boolean withReceipts) {
        if (withReceipts) {
            db.update("""
                    UPDATE teaching_check_in_round_results SET closed_at=LEAST(?,expires_at)
                    WHERE school_id=? AND lesson_id=? AND closed_at IS NULL AND round_id IN (
                      SELECT round_id FROM teaching_check_in_rounds WHERE school_id=? AND lesson_id=?
                    )
                    """, Timestamp.from(closedAt.truncatedTo(ChronoUnit.MICROS)), school, lessonId, school, lessonId);
        }
        db.update("DELETE FROM teaching_check_in_rounds WHERE lesson_id=? AND school_id=?", lessonId, school);
    }

    void end(Round round, Instant closedAt) {
        if (receiptsReady()) {
            db.update("UPDATE teaching_check_in_round_results SET closed_at=? WHERE round_id=? AND closed_at IS NULL",
                    Timestamp.from(closedAt), round.id());
        }
        db.update("DELETE FROM teaching_check_in_rounds WHERE lesson_id=? AND school_id=? AND round_id=?",
                round.lessonId(), round.school(), round.id());
    }

    void recordParticipant(Round round, String studentId) {
        if (!receiptsReady()) return;
        int added;
        try {
            // An in-flight round started on an older release may have no complete counter.
            added = db.update("""
                    INSERT INTO teaching_check_in_round_participants (round_id,student_id)
                    SELECT round_id,? FROM teaching_check_in_round_results WHERE round_id=? AND closed_at IS NULL
                    """, studentId, round.id());
        } catch (DuplicateKeyException alreadyCounted) {
            return;
        }
        if (added == 1 && db.update("""
                UPDATE teaching_check_in_round_results SET signed_count=signed_count+1
                WHERE round_id=? AND closed_at IS NULL
                """, round.id()) != 1) {
            throw new IllegalStateException("Classroom round result changed before saving attendance");
        }
    }

    RoundReceipt currentReceipt(Round round) {
        if (!receiptsReady()) return null;
        return db.query("""
                SELECT round_id,method,signed_count,closed_at AS ended_at,%s AS location_required FROM teaching_check_in_round_results
                WHERE round_id=? AND closed_at IS NULL
                """.formatted(receiptLocationReady() ? "location_required" : "NULL"),
                this::receipt, round.id()).stream().findFirst().orElse(null);
    }

    RoundReceipt latestClosedReceipt(long school, String lessonId, long teacher, String signature, Instant now) {
        if (!receiptsReady()) return null;
        return db.query("""
                SELECT round_id,method,signed_count,COALESCE(closed_at,expires_at) AS ended_at,%s AS location_required
                FROM teaching_check_in_round_results
                WHERE school_id=? AND lesson_id=? AND teacher_id=? AND lesson_signature=?
                    AND (closed_at IS NOT NULL OR expires_at<=?)
                ORDER BY id DESC LIMIT 1
                """.formatted(receiptLocationReady() ? "location_required" : "NULL"),
                this::receipt, school, lessonId, teacher, signature, Timestamp.from(now))
                .stream().findFirst().orElse(null);
    }

    RoundReceipt receiptForRound(long school, String lessonId, long teacher, String roundId, Instant now) {
        if (!receiptsReady()) return null;
        return db.query("""
                SELECT round_id,method,signed_count,
                  COALESCE(closed_at, CASE WHEN expires_at<=? THEN expires_at END) AS ended_at,
                  %s AS location_required
                FROM teaching_check_in_round_results
                WHERE round_id=? AND school_id=? AND lesson_id=? AND teacher_id=?
                """.formatted(receiptLocationReady() ? "location_required" : "NULL"),
                this::receipt, Timestamp.from(now), roundId, school, lessonId, teacher)
                .stream().findFirst().orElse(null);
    }

    boolean receiptsReady() {
        if (!receiptsReady) {
            receiptsReady = DatabaseTables.exists(db, "teaching_check_in_round_results")
                    && DatabaseTables.exists(db, "teaching_check_in_round_participants");
        }
        return receiptsReady;
    }

    private boolean receiptLocationReady() {
        if (!receiptLocationReady) {
            receiptLocationReady = Boolean.TRUE.equals(db.execute((ConnectionCallback<Boolean>) connection -> {
                for (String table : List.of("teaching_check_in_round_results", "TEACHING_CHECK_IN_ROUND_RESULTS")) {
                    try (var columns = connection.getMetaData().getColumns(connection.getCatalog(), connection.getSchema(), table, null)) {
                        while (columns.next()) {
                            if ("location_required".equalsIgnoreCase(columns.getString("COLUMN_NAME"))) return true;
                        }
                    }
                }
                return false;
            }));
        }
        return receiptLocationReady;
    }

    private RoundReceipt receipt(ResultSet row, int number) throws SQLException {
        Timestamp endedAt = row.getTimestamp("ended_at");
        boolean required = row.getBoolean("location_required");
        Boolean locationRequired = row.wasNull() ? null : required;
        return new RoundReceipt(row.getString("round_id"), Method.valueOf(row.getString("method")),
                row.getInt("signed_count"), endedAt == null ? null : endedAt.toInstant(), locationRequired);
    }

    void dropExpired(Instant now) {
        if (DatabaseTables.exists(db, "teaching_check_in_rounds")) {
            db.update("DELETE FROM teaching_check_in_rounds WHERE expires_at<=?", Timestamp.from(now));
        }
    }

    int failures(Round round, String studentId) {
        return db.queryForList("SELECT failures FROM teaching_check_in_attempts WHERE round_id=? AND student_id=?",
                Integer.class, round.id(), studentId).stream().findFirst().orElse(0);
    }

    void addFailure(Round round, String studentId) {
        db.update("INSERT INTO teaching_check_in_attempts (round_id,student_id,failures) VALUES (?,?,1) "
                + "ON DUPLICATE KEY UPDATE failures=failures+1", round.id(), studentId);
    }

    Proof open(Round round) {
        byte[] sealed = round.sealedProof();
        if (sealed == null || sealed.length <= NONCE_BYTES + TAG_BITS / 8) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES));
            cipher.updateAAD(aad(round));
            return json.readValue(cipher.doFinal(sealed, NONCE_BYTES, sealed.length - NONCE_BYTES), Proof.class);
        } catch (GeneralSecurityException | tools.jackson.core.JacksonException invalid) {
            return null;
        }
    }

    private byte[] seal(Round round, Proof proof) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(round));
            byte[] ciphertext = cipher.doFinal(json.writeValueAsBytes(proof));
            return ByteBuffer.allocate(nonce.length + ciphertext.length).put(nonce).put(ciphertext).array();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Unable to protect classroom check-in proof", failure);
        }
    }

    private static byte[] aad(Round round) {
        String data = String.join("|", round.lessonId(), round.id(), Long.toString(round.school()),
                Long.toString(round.teacher()), round.authority(), round.lessonSignature(), round.method().name(),
                round.startedAt().toString(), round.expiresAt().toString());
        return data.getBytes(StandardCharsets.US_ASCII);
    }

    private Round row(ResultSet row, int number) throws SQLException {
        return new Round(row.getString("lesson_id"), row.getString("round_id"), row.getLong("school_id"),
                row.getLong("teacher_id"), row.getString("authority"), row.getString("lesson_signature"),
                Method.valueOf(row.getString("method")), row.getTimestamp("started_at").toInstant(),
                row.getTimestamp("expires_at").toInstant(), row.getBytes("proof"));
    }
}
