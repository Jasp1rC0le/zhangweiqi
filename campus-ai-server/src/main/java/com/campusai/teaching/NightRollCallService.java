package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import com.campusai.exception.UnauthorizedException;
import com.campusai.security.AuthSessionService;
import com.campusai.security.TeachingRequestGate;
import com.campusai.teaching.ClassCheckInService.DeviceReviewChange;
import com.campusai.teaching.ClassCheckInService.DeviceReviewLookup;
import com.campusai.teaching.ClassCheckInService.DeviceReviewRow;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NightRollCallService {
    static final LocalTime CHECK_IN_START = LocalTime.of(21, 0);
    // opened_by is non-null. Positive ids are human accounts; zero records a system-created round.
    private static final long SYSTEM_OPENER = 0;
    static final LocalTime CHECK_IN_CUTOFF = LocalTime.of(22, 30);
    private static final String ROUND_COLUMNS = """
            r.id AS round_id, b.id AS class_id, b.name AS class_name,
            r.night_date, r.opened_at, r.closes_at, r.settled_at
            """;
    // Each date lookup uses the existing unique (school, class, date) key.
    private static final String STAFF_ROUND = """
             FROM teaching_classes b
             LEFT JOIN teaching_night_roll_call_rounds day_round
               ON day_round.school_id=b.school_id AND day_round.class_id=b.id AND day_round.night_date=?
             LEFT JOIN teaching_night_roll_call_rounds carry_round
               ON day_round.id IS NULL AND carry_round.school_id=b.school_id AND carry_round.class_id=b.id
              AND carry_round.night_date=? AND carry_round.closes_at>?
             LEFT JOIN teaching_night_roll_call_rounds r ON r.id=COALESCE(day_round.id,carry_round.id)
            """;
    private static final String LIVE_DAY_LEAVE = """
            COALESCE((SELECT MAX(CASE WHEN d.status='APPROVED' THEN 2 ELSE 1 END)
             FROM teaching_day_leave_applications d
             WHERE d.school_id=r.school_id AND d.student_id=m.student_id AND d.request_kind='LEAVE'
               AND d.status IN ('APPROVED','PENDING') AND d.from_date<=r.night_date AND d.to_date>=r.night_date
               AND (r.settled_at IS NULL OR d.reviewed_at IS NULL OR d.reviewed_at<=r.closes_at)),0)
            """;
    private volatile Boolean excusedSnapshotAvailable;

    private boolean hasExcusedSnapshot() {
        Boolean known = excusedSnapshotAvailable;
        if (known != null) return known;
        synchronized (this) {
            if (excusedSnapshotAvailable == null) {
                excusedSnapshotAvailable = DatabaseTables.hasColumn(db, "teaching_night_roll_call_members", "excused_snapshot");
            }
            return Boolean.TRUE.equals(excusedSnapshotAvailable);
        }
    }

    private String memberColumns() {
        String leaveExpr = hasExcusedSnapshot()
                ? "CASE WHEN m.excused_snapshot IS NOT NULL THEN CASE WHEN m.excused_snapshot=1 THEN 2 ELSE 0 END ELSE " + LIVE_DAY_LEAVE + " END"
                : LIVE_DAY_LEAVE;
        return """
                m.student_id, m.checked_at, m.follow_up, m.follow_up_at, m.revision,
                s.student_number, s.name, s.user_id IS NOT NULL AS linked,
                """ + leaveExpr + " AS leave_state";
    }
    private static final String ROSTER = """
             FROM teaching_night_roll_call_members m
             JOIN teaching_night_roll_call_rounds r ON r.id=m.round_id
             JOIN teaching_students s ON s.id=m.student_id AND s.school_id=r.school_id
            """;

    private final JdbcTemplate db;
    private final TeachingService teaching;
    private final NightRollCallBoundary boundary;
    private final CheckInDeviceReviews devices;
    private final NightRollCallDeviceReviews reviews;
    private final AuthSessionService sessions;
    private final Clock clock = Clock.systemUTC();
    private volatile boolean schemaAvailable;

    public NightRollCallService(JdbcTemplate db, TeachingService teaching, NightRollCallBoundary boundary,
            CheckInDeviceReviews devices, NightRollCallDeviceReviews reviews, AuthSessionService sessions) {
        this.db = db;
        this.teaching = teaching;
        this.boundary = boundary;
        this.devices = devices;
        this.reviews = reviews;
        this.sessions = sessions;
    }

    public enum Status { WAITING, SIGNED, EXCUSED, MISSED }
    public enum FollowUp { CONTACTED, UNREACHABLE }
    public record Position(Double latitude, Double longitude, Double accuracy) {}
    public record Start(LocalDate date, Integer durationMinutes) {}
    public record FollowUpInput(FollowUp outcome, Integer revision) {}
    public record DeviceReviewInput(String code, DeviceReviewChange change) {}
    public record Round(String id, String classId, String className, LocalDate date, Instant openedAt, Instant closesAt,
                        @JsonIgnore Instant settledAt) {
        public Round(String id, String classId, String className, LocalDate date, Instant openedAt, Instant closesAt) {
            this(id, classId, className, date, openedAt, closesAt, null);
        }
        boolean open(Instant now) { return !now.isBefore(openedAt) && now.isBefore(closesAt); }
        boolean continuesFromPreviousDay(LocalDate day) {
            return date.equals(day.minusDays(1)) && closesAt.isAfter(dayStart(day));
        }
    }
    public record StudentRound(Round round, Status status, Instant checkedAt, boolean leavePending, FollowUp followUp,
                               String deviceReviewCode,
                               @JsonInclude(JsonInclude.Include.NON_NULL) Instant deviceReviewExpiresAt,
                               @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean deviceReviewComplete,
                               @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean browserReserved) {
        public StudentRound(Round round, Status status, Instant checkedAt, boolean leavePending, FollowUp followUp, String deviceReviewCode) {
            this(round, status, checkedAt, leavePending, followUp, deviceReviewCode, null, false, false);
        }
        StudentRound withReview(String value, Instant requestedAt, boolean browserApproved) {
            var review = PendingDeviceReviews.studentReview(value, requestedAt, round.closesAt(), browserApproved);
            return status == Status.WAITING && review != null
                    ? new StudentRound(round, status, checkedAt, leavePending, followUp,
                       review.code(), review.expiresAt(), review.complete(), false) : this;
        }
        StudentRound withoutDeviceReview() {
            return deviceReviewCode == null && !deviceReviewComplete ? this
                    : new StudentRound(round, status, checkedAt, leavePending, followUp, null);
        }
        StudentRound withBrowserReservation() {
            return new StudentRound(round, status, checkedAt, leavePending, followUp, null, null, false, true);
        }
    }
    public record StudentDesk(Instant serverNow, int maxAccuracyMeters, List<StudentRound> rounds,
                              @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean otherStudentReviewPending) {
        public StudentDesk(Instant serverNow, int maxAccuracyMeters, List<StudentRound> rounds) {
            this(serverNow, maxAccuracyMeters, rounds, false);
        }
        @JsonProperty public CheckInWindow checkInWindow() { return window(date(null, serverNow)); }
    }
    public record Member(String studentId, String studentNumber, String name, boolean accountLinked, Status status,
                         Instant checkedAt, boolean leavePending, FollowUp followUp, Instant followedAt, int revision) {}
    public record Counts(int expected, int signed, int excused, int waiting, int unconfirmed, int contacted) {}
    public record ClassSummary(String id, String name, String college, Round round, Counts counts) {}
    public record StaffDesk(LocalDate date, Instant serverNow, boolean canStart, List<ClassSummary> classes,
                            Instant checkInClosesAt) {
        public StaffDesk(LocalDate date, Instant serverNow, boolean canStart, List<ClassSummary> classes) {
            this(date, serverNow, canStart, classes, nightDeadline(date));
        }
        @JsonProperty public CheckInWindow checkInWindow() { return window(date); }
    }
    public record CheckInWindow(Instant opensAt, Instant closesAt) {
        boolean contains(Instant time) { return !time.isBefore(opensAt) && time.isBefore(closesAt); }
    }
    record ScheduledClass(long school, String classId, LocalDate day) {}
    public record ClassDetail(Instant serverNow, Round round, List<Member> members, int deviceReviewCount) {}

    private record Actor(long user, long school, String role, List<String> views) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StudentDesk student(long user) {
        return student(user, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StudentDesk student(long user, String provedSession, String digest) {
        return student(user, provedSession, digest, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StudentDesk studentOn(long user, LocalDate requestedDate) {
        return student(user, null, null, requestedDate);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StudentDesk student(long user, String provedSession, String digest, LocalDate requestedDate) {
        Actor actor = actor(user);
        requireStudent(actor);
        Instant now = clock.instant();
        var args = new ArrayList<Object>(Arrays.asList(user, provedSession, digest, PendingDeviceReviews.cutoff(now), actor.school(), user));
        if (requestedDate != null) args.add(date(requestedDate, now));
        boolean readApproval = provedSession != null && digest != null && devices.available();
        var rounds = readSettledResults(actor.school(), now, () -> studentRounds(args, requestedDate, now, readApproval), StudentRound::round);
        var waiting = rounds.stream().filter(round -> round.status() == Status.WAITING).map(round -> round.round().id()).toList();
        var students = digest == null || waiting.isEmpty() ? List.<String>of() : studentIds(actor, false);
        boolean otherReview = students.size() == 1
                && devices.hasOtherPendingStudent(students.get(0), digest, now, teaching.rostersEnabled());
        if (otherReview) {
            rounds = rounds.stream().map(StudentRound::withoutDeviceReview).toList();
        } else if (students.size() == 1) {
            var reserved = reviews.reservedRounds(students.get(0), digest, waiting);
            rounds = rounds.stream()
                    .map(round -> reserved.contains(round.round().id()) ? round.withBrowserReservation() : round).toList();
        }
        return new StudentDesk(now, NightRollCallBoundary.MAX_ACCURACY_METERS, rounds, otherReview);
    }

    private List<StudentRound> studentRounds(List<Object> args, LocalDate requestedDate, Instant now, boolean readApproval) {
        String approved = readApproval ? CheckInDeviceReviews.APPROVED_REQUEST_BROWSER : "FALSE";
        return db.query("SELECT " + ROUND_COLUMNS + ", " + memberColumns() + ", q.review_code, q.requested_at AS review_requested_at, "
                + approved + " AS review_complete" + ROSTER + """
                 JOIN teaching_classes b ON b.id=r.class_id AND b.school_id=r.school_id
                 LEFT JOIN teaching_night_roll_call_device_reviews q ON q.round_id=r.id AND q.student_id=m.student_id
                   AND q.requester_id=? AND q.session_id=? AND q.device_digest=? AND q.requested_at>?
                 WHERE r.school_id=? AND s.user_id=?
                """ + (requestedDate == null ? "" : " AND r.night_date=?") + " ORDER BY r.opened_at DESC,r.id DESC LIMIT 15",
                (row, index) -> studentRound(row, now).withReview(row.getString("review_code"),
                        instant(row, "review_requested_at"), row.getBoolean("review_complete")),
                args.toArray());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
    public StudentRound checkIn(long user, String session, String roundId, String digest, Position position) {
        requireId(roundId);
        Actor actor = actor(user);
        requireStudent(actor);
        boolean browserLocked = devices.tryLockBrowser(digest, clock.instant());
        String studentId = lockStudent(actor);
        var current = ownRound(actor, roundId, studentId);
        if (current.status() == Status.SIGNED || current.status() == Status.EXCUSED) return current;
        if (!current.round().open(clock.instant())) throw failure(HttpStatus.CONFLICT, "这轮晚点名已截止，请联系本班辅导员");
        CheckInDeviceReviews.requireBrowserLock(browserLocked);
        teaching.requireCheckInDeviceAvailable(actor.school(), studentId, digest);
        if (position == null) throw failure(HttpStatus.BAD_REQUEST, "请重新获取位置");
        boundary.requireInside(position.latitude(), position.longitude(), position.accuracy());
        if (devices.admitted(actor.school(), studentId, user, digest)) return recordCheckIn(current, studentId, null);
        // Serialize code allocation only for unfamiliar browsers.
        db.queryForObject("SELECT id FROM teaching_night_roll_call_rounds WHERE id=? AND school_id=? FOR UPDATE",
                String.class, roundId, actor.school());
        Instant now = requireOpen(current.round());
        devices.requireNoOtherPendingStudent(studentId, digest, now, teaching.rostersEnabled());
        var pending = reviews.request(roundId, studentId, user, session, digest, now);
        return current.withReview(pending.code(), pending.requestedAt(), false);
    }

    private StudentRound recordCheckIn(StudentRound current, String studentId, Instant reviewExpiresAt) {
        Round round = current.round();
        // Shared by concurrent sign-ins, held until the surrounding session check commits or rolls back.
        var deadlines = db.query("""
                SELECT closes_at FROM teaching_night_roll_call_rounds WHERE id=? AND settled_at IS NULL FOR SHARE
                """, (row, index) -> instant(row, "closes_at"), round.id());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (deadlines.isEmpty() || !now.isBefore(deadlines.get(0)))
            throw failure(HttpStatus.CONFLICT, "这轮晚点名已截止，请联系本班辅导员");
        if (reviewExpiresAt != null && !now.isBefore(reviewExpiresAt)) throw PendingDeviceReviews.expired();
        db.update("UPDATE teaching_night_roll_call_members SET checked_at=? WHERE round_id=? AND student_id=?",
                Timestamp.from(now), round.id(), studentId);
        reviews.clear(round.id(), studentId);
        return new StudentRound(round, Status.SIGNED, now, current.leavePending(), null, null);
    }

    private Instant requireOpen(Round round) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!round.open(now)) throw failure(HttpStatus.CONFLICT, "这轮晚点名已截止，请联系本班辅导员");
        return now;
    }

    // Shared by submissions and approvals to serialize with school binding changes and leave decisions.
    private String lockStudent(Actor actor) {
        var ids = studentIds(actor, true);
        if (ids.size() != 1) throw failure(HttpStatus.FORBIDDEN, "请先关联有效的本人学籍");
        return ids.get(0);
    }

    private List<String> studentIds(Actor actor, boolean lock) {
        return db.queryForList("""
                SELECT s.id FROM teaching_students s WHERE s.school_id=? AND s.user_id=?
                """ + teaching.intakeActive("s") + (lock ? " FOR UPDATE" : ""), String.class, actor.school(), actor.user());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StaffDesk staff(long user, String view, LocalDate requestedDate) {
        Actor actor = staffActor(user, view);
        Instant now = clock.instant();
        LocalDate date = date(requestedDate, now);
        var classes = readSettledResults(actor.school(), now,
                () -> staffClasses(actor, view, requestedDate, date, now), ClassSummary::round);
        return new StaffDesk(date, now, false, classes);
    }

    private List<ClassSummary> staffClasses(Actor actor, String view, LocalDate requestedDate, LocalDate date, Instant now) {
        boolean snapshot = hasExcusedSnapshot();
        String excusedCond = snapshot
                ? "(m.excused_snapshot=1 OR (m.excused_snapshot IS NULL AND d.student_id IS NOT NULL))"
                : "d.student_id IS NOT NULL";
        String notExcusedCond = snapshot
                ? "(m.excused_snapshot=0 OR (m.excused_snapshot IS NULL AND d.student_id IS NULL))"
                : "d.student_id IS NULL";
        return db.query("SELECT " + ROUND_COLUMNS + """
                , b.college, COUNT(DISTINCT m.student_id) AS expected,
                  COUNT(DISTINCT CASE WHEN m.checked_at IS NOT NULL THEN m.student_id END) AS signed,
                  COUNT(DISTINCT CASE WHEN m.checked_at IS NULL AND """ + excusedCond + """
                  THEN m.student_id END) AS excused,
                  COUNT(DISTINCT CASE WHEN m.checked_at IS NULL AND """ + notExcusedCond + """
                                      AND m.follow_up='CONTACTED' THEN m.student_id END) AS contacted
                """ + STAFF_ROUND + """
                 LEFT JOIN teaching_night_roll_call_members m ON m.round_id=r.id
                 LEFT JOIN teaching_day_leave_applications d
                   ON d.school_id=r.school_id AND d.student_id=m.student_id
                  AND d.request_kind='LEAVE' AND d.status='APPROVED'
                  AND d.from_date<=r.night_date AND d.to_date>=r.night_date
                  AND (r.settled_at IS NULL OR d.reviewed_at IS NULL OR d.reviewed_at<=r.closes_at)
                 WHERE b.school_id=?
                """ + classGrant(view) + """
                 GROUP BY b.school_id,b.id,b.name,b.college,r.id,r.night_date,r.opened_at,r.closes_at,r.settled_at
                 ORDER BY b.college,b.name,b.id
                """, (row, index) -> {
            Round round = row.getString("round_id") == null ? null : round(row);
            int expected = row.getInt("expected"), signed = row.getInt("signed"), excused = row.getInt("excused");
            int waiting = round != null && now.isBefore(round.closesAt()) ? expected - signed - excused : 0;
            int contacted = row.getInt("contacted");
            Counts counts = new Counts(expected, signed, excused, waiting,
                    expected - signed - excused - waiting - contacted, contacted);
            return new ClassSummary(row.getString("class_id"), row.getString("class_name"),
                    row.getString("college"), round, counts);
        }, classArgs(actor, view, date, requestedDate == null ? date.minusDays(1) : null,
                Timestamp.from(dayStart(date)), actor.school()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ClassDetail classDetail(long user, String view, String classId, LocalDate requestedDate) {
        requireId(classId);
        Actor actor = staffActor(user, view);
        Instant now = clock.instant();
        requireClass(actor, view, classId, false);
        LocalDate date = date(requestedDate, now);
        Round round = db.query("SELECT " + ROUND_COLUMNS + STAFF_ROUND + " WHERE b.school_id=? AND b.id=? AND r.id IS NOT NULL",
                (row, index) -> round(row), date, requestedDate == null ? date.minusDays(1) : null,
                Timestamp.from(dayStart(date)), actor.school(), classId).stream().findFirst().orElse(null);
        if (round == null) return new ClassDetail(now, null, List.of(), 0);
        if (settleClosedRounds(actor.school(), now, List.of(round))) requireClass(actor, view, classId, false);
        var members = db.query("SELECT " + memberColumns() + ROSTER + """
                 WHERE r.id=? AND r.school_id=? ORDER BY s.student_number,m.student_id
                """, (row, index) -> member(row, round, now), round.id(), actor.school());
        int reviewCount = "COUNSELOR".equals(view) && round.open(now) ? reviews.count(round.id(), actor.school(), now) : 0;
        return new ClassDetail(now, round, members, reviewCount);
    }

    private <T> List<T> readSettledResults(long school, Instant observedAt, Supplier<List<T>> load, Function<T, Round> roundFor) {
        var rows = load.get();
        if (!settleClosedRounds(school, observedAt, rows.stream().map(roundFor).toList())) return rows;
        // READ COMMITTED creates a roster snapshot after the barrier. Scope may have changed between reads.
        var current = load.get();
        if (current.stream().map(roundFor).anyMatch(round -> needsSettlement(round, observedAt))) throw new SettlementPending();
        return current;
    }

    private static boolean needsSettlement(Round round, Instant observedAt) {
        return round != null && round.settledAt() == null && !observedAt.isBefore(round.closesAt());
    }

    private boolean settleClosedRounds(long school, Instant observedAt, List<Round> rounds) {
        var candidates = rounds.stream().filter(round -> needsSettlement(round, observedAt))
                .map(Round::id).distinct().sorted().toList();
        if (candidates.isEmpty()) return false;
        // Take the exclusive lock only for a closed round. NOWAIT keeps lookups from piling up behind a write.
        var scope = new ArrayList<Object>(List.of(school, Timestamp.from(observedAt)));
        scope.addAll(candidates);
        var where = "school_id=? AND closes_at<=? AND settled_at IS NULL AND id IN ("
                + String.join(",", Collections.nCopies(candidates.size(), "?")) + ")";
        List<String> locked;
        try {
            locked = db.queryForList("SELECT id FROM teaching_night_roll_call_rounds FORCE INDEX(PRIMARY) WHERE "
                    + where + " ORDER BY id FOR UPDATE NOWAIT", String.class, scope.toArray());
        } catch (DataAccessException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql && sql.getErrorCode() == 3572)
                throw new SettlementPending();
            throw failure;
        }
        if (!locked.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(locked.size(), "?"));
            if (hasExcusedSnapshot()) {
                var snapArgs = new ArrayList<Object>(List.of(school));
                snapArgs.addAll(locked);
                db.update("""
                        UPDATE teaching_night_roll_call_members m
                        JOIN teaching_night_roll_call_rounds r ON r.id=m.round_id
                        SET m.excused_snapshot = CASE
                            WHEN m.checked_at IS NULL AND EXISTS(
                                SELECT 1 FROM teaching_day_leave_applications d
                                WHERE d.school_id=r.school_id AND d.student_id=m.student_id
                                  AND d.request_kind='LEAVE' AND d.status='APPROVED'
                                  AND d.from_date<=r.night_date AND d.to_date>=r.night_date
                                  AND (d.reviewed_at IS NULL OR d.reviewed_at<=r.closes_at)
                            ) THEN 1 ELSE 0 END
                        WHERE r.school_id=? AND r.id IN (""" + placeholders + ") AND m.excused_snapshot IS NULL", snapArgs.toArray());
            }
            var arguments = new ArrayList<Object>(List.of(Timestamp.from(observedAt), school));
            arguments.addAll(locked);
            db.update("UPDATE teaching_night_roll_call_rounds SET settled_at=? WHERE school_id=? AND id IN ("
                    + placeholders + ")", arguments.toArray());
        }
        return true;
    }

    static final class SettlementPending extends ResponseStatusException {
        SettlementPending() {
            super(HttpStatus.SERVICE_UNAVAILABLE, "本轮晚点名正在核对最后的打卡，请稍后重试");
        }

        @Override public HttpHeaders getHeaders() {
            var headers = new HttpHeaders();
            headers.set(TeachingRequestGate.ADMISSION_HEADER, "rejected");
            headers.set(HttpHeaders.RETRY_AFTER, "1");
            headers.setCacheControl(CacheControl.noStore());
            return headers;
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
    public Round start(long user, String classId, Start input) {
        requireId(classId);
        LocalDate requestedDate = startDate(input);
        Actor actor = staffActor(user, "COUNSELOR");
        requireClass(actor, "COUNSELOR", classId, false);
        return publishedRound(actor.school(), classId, requestedDate);
    }

    private static LocalDate startDate(Start input) {
        if (input == null || input.date() == null) throw failure(HttpStatus.BAD_REQUEST, "请选择晚点名日期");
        return input.date();
    }

    // Older clients may replay a publish request. Only return an already published, authorized round.
    private Round publishedRound(long school, String classId, LocalDate day) {
        Round round = classRound(school, classId, day);
        if (round != null) return round;
        throw failure(HttpStatus.CONFLICT, "晚点名每天北京时间 21:00 自动开放，22:30 截止");
    }

    static CheckInWindow window(LocalDate date) {
        return new CheckInWindow(date.atTime(CHECK_IN_START).atZone(TeachingService.ZONE).toInstant(), nightDeadline(date));
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public List<ScheduledClass> dueClasses() {
        Instant now = clock.instant();
        LocalDate day = date(null, now);
        if (!window(day).contains(now) || !boundary.configured()) return List.of();
        requireSchema();
        return db.query("""
                SELECT b.school_id,b.id FROM teaching_classes b
                JOIN schools school ON school.id=b.school_id AND school.status=1 AND school.code=?
                WHERE NOT EXISTS (SELECT 1 FROM teaching_night_roll_call_rounds r
                       WHERE r.school_id=b.school_id AND r.class_id=b.id AND r.night_date=?)
                  AND EXISTS (SELECT 1 FROM teaching_students s WHERE s.school_id=b.school_id AND s.class_id=b.id
                """ + activeStudent() + ") ORDER BY b.school_id,b.id",
                (row, index) -> new ScheduledClass(row.getLong(1), row.getString(2), day),
                NightRollCallBoundary.SCHOOL_CODE, day);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
    public void openScheduledClass(ScheduledClass target) {
        CheckInWindow hours = window(target.day());
        if (!hours.contains(clock.instant()) || !boundary.enabledFor(db, target.school())) return;
        // Serialize workers on this class, then re-read the date key under READ COMMITTED.
        var locked = db.queryForList("SELECT id FROM teaching_classes WHERE school_id=? AND id=? FOR UPDATE",
                String.class, target.school(), target.classId());
        if (locked.isEmpty() || classRound(target.school(), target.classId(), target.day()) != null) return;
        Instant now = clock.instant();
        if (!hours.contains(now)) return;
        if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM teaching_night_roll_call_rounds
                  WHERE school_id=? AND class_id=? AND closes_at>?)
                """, Boolean.class, target.school(), target.classId(), Timestamp.from(now)))) return;
        String id = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO teaching_night_roll_call_rounds(id,school_id,class_id,night_date,opened_by,opened_at,closes_at)
                VALUES(?,?,?,?,?,?,?)
                """, id, target.school(), target.classId(), target.day(), SYSTEM_OPENER,
                Timestamp.from(hours.opensAt()), Timestamp.from(hours.closesAt()));
        int members = db.update("""
                INSERT INTO teaching_night_roll_call_members(round_id,student_id)
                SELECT ?,s.id FROM teaching_students s WHERE s.school_id=? AND s.class_id=?
                """ + activeStudent(), id, target.school(), target.classId());
        if (members == 0 || !hours.contains(clock.instant())) {
            // Roll back the new round if the roster emptied or the window ended while it was being prepared.
            throw failure(HttpStatus.CONFLICT, "班级名单或打卡时间已变化");
        }
        reviews.clearExpired(target.school(), target.classId(), now);
    }

    static Instant nightDeadline(LocalDate date) {
        return date.atTime(CHECK_IN_CUTOFF).atZone(TeachingService.ZONE).toInstant();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<DeviceReviewRow> pendingDevices(long user, String roundId) {
        Actor reviewer = staffActor(user, "COUNSELOR");
        reviewRound(reviewer, roundId);
        devices.requireAvailable();
        return reviews.visible(roundId, reviewer.school(), user, clock.instant());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DeviceReviewRow findPendingDevice(long user, String roundId, DeviceReviewLookup input) {
        String code = reviewCode(input == null ? null : input.code());
        if (input.requestId() != null) requireId(input.requestId());
        Actor reviewer = staffActor(user, "COUNSELOR");
        reviewRound(reviewer, roundId);
        devices.requireAvailable();
        return reviews.match(roundId, reviewer.school(), user, code, input.requestId(), clock.instant());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
    public StudentRound approveDevice(long user, String roundId, String requestId, DeviceReviewInput input) {
        requireId(requestId);
        String code = reviewCode(input == null ? null : input.code());
        Actor reviewer = staffActor(user, "COUNSELOR");
        reviewRound(reviewer, roundId);
        var observed = reviews.pending(roundId, requestId);
        if (observed == null || observed.requesterId() == user)
            throw failure(HttpStatus.NOT_FOUND, "当前没有可处理的设备核验");
        observed.requireFresh(clock.instant());

        CheckInDeviceReviews.requireBrowserLock(devices.tryLockBrowser(observed.digest(), clock.instant()));
        Actor student = actor(observed.requesterId());
        requireStudent(student);
        String studentId = lockStudent(student);
        var current = ownRound(student, roundId, studentId);
        reviewRound(reviewer, roundId);
        var pending = reviews.pending(roundId, requestId);
        if (student.school() != reviewer.school() || pending == null || !pending.digest().equals(observed.digest())
                || !studentId.equals(pending.studentId())
                || student.user() != pending.requesterId() || current.status() != Status.WAITING)
            throw failure(HttpStatus.CONFLICT, "本轮核验状态已变化，请刷新名单");
        if (!MessageDigest.isEqual(pending.code().getBytes(StandardCharsets.US_ASCII), code.getBytes(StandardCharsets.US_ASCII)))
            throw failure(HttpStatus.BAD_REQUEST, "核验码不一致，请当面核对学生页面");
        devices.requireReviewChange(student.school(), pending, input.change());
        try {
            sessions.requireActiveForWrite(pending.sessionId(), pending.requesterId());
        } catch (UnauthorizedException expired) {
            throw failure(HttpStatus.CONFLICT, "学生会话已失效，请让学生重新打卡获取核验码");
        }
        Instant now = requireOpen(current.round());
        pending.requireFresh(now);
        teaching.claimCheckInDevice(student.school(), studentId, pending.digest(), now);
        devices.activate(student.school(), pending, user, now);
        var recorded = recordCheckIn(current, studentId, pending.expiresAt());
        devices.recordApproval(student.school(), user, CheckInDeviceReviews.ReceiptScope.NIGHT,
                roundId, roundId, pending, recorded.checkedAt());
        return recorded;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CheckInDeviceReviews.ApprovalReceipt deviceApprovalReceipt(long user, String roundId, String requestId) {
        requireId(requestId);
        var reviewer = staffActor(user, "COUNSELOR");
        authorizedReviewRound(reviewer, roundId);
        return devices.approvalReceipt(reviewer.school(), user, CheckInDeviceReviews.ReceiptScope.NIGHT, roundId, requestId);
    }

    private static String reviewCode(String code) {
        if (code == null || !code.matches("[0-9]{6}"))
            throw failure(HttpStatus.BAD_REQUEST, "请输入学生手机上的 6 位核验码");
        return code;
    }

    private void reviewRound(Actor reviewer, String roundId) {
        requireOpen(authorizedReviewRound(reviewer, roundId));
    }

    private Round authorizedReviewRound(Actor reviewer, String roundId) {
        requireId(roundId);
        return db.query("SELECT " + ROUND_COLUMNS + """
                 FROM teaching_night_roll_call_rounds r
                 JOIN teaching_classes b ON b.id=r.class_id AND b.school_id=r.school_id
                 WHERE r.id=? AND r.school_id=?
                """ + classGrant("COUNSELOR"), (row, index) -> round(row), roundId, reviewer.school(), reviewer.user())
                .stream().findFirst().orElseThrow(() -> failure(HttpStatus.NOT_FOUND, "这轮晚点名不在你的负责范围"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
    public Member followUp(long user, String view, String roundId, String studentId, FollowUpInput input) {
        requireId(roundId);
        requireId(studentId);
        if (input == null || input.outcome() == null || input.revision() == null || input.revision() < 0) {
            throw failure(HttpStatus.BAD_REQUEST, "请选择核实结果");
        }
        Actor actor = staffActor(user, view);
        Round round = db.query("SELECT " + ROUND_COLUMNS + """
                 FROM teaching_night_roll_call_rounds r
                 JOIN teaching_classes b ON b.id=r.class_id AND b.school_id=r.school_id
                 WHERE r.id=? AND r.school_id=?
                """ + classGrant(view), (row, index) -> round(row), classArgs(actor, view, roundId, actor.school()))
                .stream().findFirst().orElseThrow(() -> failure(HttpStatus.NOT_FOUND, "这轮晚点名不在你的负责范围"));
        if (db.queryForList("""
                SELECT s.id FROM teaching_students s WHERE s.school_id=? AND s.id=?
                  AND EXISTS (SELECT 1 FROM teaching_night_roll_call_members m WHERE m.round_id=? AND m.student_id=s.id)
                FOR UPDATE
                """, String.class, actor.school(), studentId, roundId).isEmpty()) {
            throw failure(HttpStatus.NOT_FOUND, "学生不在本轮名单中");
        }
        Instant now = clock.instant();
        Member current = readMember(round, actor.school(), studentId, now);
        if (current.status() != Status.MISSED)
            throw failure(HttpStatus.CONFLICT, "只有截止后未打卡且没有有效请假的学生需要核实");
        if (current.followUp() == input.outcome()) return current;
        if (current.revision() != input.revision())
            throw failure(HttpStatus.CONFLICT, "核实结果已更新，请刷新后再处理");
        db.update("""
                UPDATE teaching_night_roll_call_members
                SET follow_up=?,follow_up_by=?,follow_up_at=?,revision=revision+1 WHERE round_id=? AND student_id=?
                """, input.outcome().name(), user, Timestamp.from(now), roundId, studentId);
        return readMember(round, actor.school(), studentId, now);
    }

    private Actor actor(long user) {
        var access = teaching.access(user);
        if (!access.nightRollCallEnabled()) throw failure(HttpStatus.SERVICE_UNAVAILABLE, "本校尚未启用晚点名");
        requireSchema();
        return db.query("""
                SELECT u.school_id,u.role FROM users u JOIN schools b ON b.id=u.school_id
                WHERE u.id=? AND u.status=1 AND b.status=1 AND b.code=?
                """, (row, index) -> new Actor(user, row.getLong(1), row.getString(2), access.views()),
                user, NightRollCallBoundary.SCHOOL_CODE)
                .stream().findFirst().orElseThrow(() -> failure(HttpStatus.FORBIDDEN, "账号不可用"));
    }

    private void requireSchema() {
        if (!schemaAvailable) {
            schemaAvailable = DatabaseTables.hasColumn(db, "teaching_night_roll_call_rounds", "settled_at")
                    && DatabaseTables.exists(db, "teaching_night_roll_call_members")
                    && DatabaseTables.exists(db, "teaching_night_roll_call_device_reviews")
                    && DatabaseTables.exists(db, "teaching_day_leave_applications");
            if (!schemaAvailable) throw failure(HttpStatus.SERVICE_UNAVAILABLE, "晚点名数据表尚未就绪");
        }
    }

    private static void requireStudent(Actor actor) {
        if (!actor.views().contains("STUDENT")) throw failure(HttpStatus.FORBIDDEN, "请先关联本人学籍");
    }

    private Actor staffActor(long user, String view) {
        Actor actor = actor(user);
        boolean allowed = "ADMIN".equals(view) ? "ADMIN".equals(actor.role())
                : TeachingService.isLeaveApproverView(view) && actor.views().contains(view);
        if (!allowed) throw failure(HttpStatus.FORBIDDEN, "当前身份没有晚点名管理权限");
        return actor;
    }

    private String activeStudent() {
        return teaching.intakeActive("s") + (teaching.lifecycleEnabled() ? """
                AND NOT EXISTS (SELECT 1 FROM teaching_student_lifecycle x
                                WHERE x.student_id=s.id AND x.school_id=s.school_id AND x.status='LEFT')
                """ : "");
    }

    private String requireClass(Actor actor, String view, String classId, boolean lock) {
        var names = db.queryForList("SELECT b.name FROM teaching_classes b WHERE b.school_id=? AND b.id=?"
                + classGrant(view) + (lock ? " FOR UPDATE" : ""), String.class, classArgs(actor, view, actor.school(), classId));
        if (names.isEmpty()) throw failure(HttpStatus.NOT_FOUND, "班级不在你的负责范围");
        return names.get(0);
    }

    private static String classGrant(String view) {
        return "ADMIN".equals(view) ? "" : " AND " + TeachingService.leaveClassGrant(view, "b");
    }

    private static Object[] classArgs(Actor actor, String view, Object... args) {
        if ("ADMIN".equals(view)) return args;
        Object[] scoped = Arrays.copyOf(args, args.length + 1);
        scoped[args.length] = actor.user();
        return scoped;
    }

    private Round classRound(long school, String classId, LocalDate date) {
        return db.query("SELECT " + ROUND_COLUMNS + """
                 FROM teaching_night_roll_call_rounds r
                 JOIN teaching_classes b ON b.id=r.class_id AND b.school_id=r.school_id
                 WHERE r.school_id=? AND r.class_id=? AND r.night_date=?
                """, (row, index) -> round(row), school, classId, date).stream().findFirst().orElse(null);
    }

    private StudentRound ownRound(Actor actor, String roundId, String studentId) {
        return db.query("SELECT " + ROUND_COLUMNS + ", " + memberColumns() + ROSTER + """
                 JOIN teaching_classes b ON b.id=r.class_id AND b.school_id=r.school_id
                 WHERE r.id=? AND r.school_id=? AND m.student_id=? AND s.user_id=?
                """, (row, index) -> studentRound(row, clock.instant()), roundId, actor.school(), studentId, actor.user())
                .stream().findFirst().orElseThrow(() -> failure(HttpStatus.NOT_FOUND, "没有找到本人的这轮晚点名"));
    }

    private Member readMember(Round round, long school, String studentId, Instant now) {
        return db.query("SELECT " + memberColumns() + ROSTER + " WHERE r.id=? AND r.school_id=? AND m.student_id=?",
                (row, index) -> member(row, round, now), round.id(), school, studentId).stream().findFirst()
                .orElseThrow(() -> failure(HttpStatus.NOT_FOUND, "学生不在本轮名单中"));
    }

    private static Round round(ResultSet row) throws SQLException {
        return new Round(row.getString("round_id"), row.getString("class_id"), row.getString("class_name"),
                row.getObject("night_date", LocalDate.class), instant(row, "opened_at"), instant(row, "closes_at"),
                instant(row, "settled_at"));
    }

    private static StudentRound studentRound(ResultSet row, Instant now) throws SQLException {
        Round round = round(row);
        Member member = member(row, round, now);
        return new StudentRound(round, member.status(), member.checkedAt(), member.leavePending(), member.followUp(), null);
    }

    private static Member member(ResultSet row, Round round, Instant now) throws SQLException {
        Instant checkedAt = instant(row, "checked_at");
        int leave = row.getInt("leave_state");
        Status status = checkedAt != null ? Status.SIGNED : leave == 2 ? Status.EXCUSED
                : now.isBefore(round.closesAt()) ? Status.WAITING : Status.MISSED;
        String outcome = status == Status.MISSED ? row.getString("follow_up") : null;
        return new Member(row.getString("student_id"), row.getString("student_number"), row.getString("name"),
                row.getBoolean("linked"), status, checkedAt, leave == 1, outcome == null ? null : FollowUp.valueOf(outcome),
                outcome == null ? null : instant(row, "follow_up_at"), row.getInt("revision"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp timestamp = row.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static LocalDate date(LocalDate input, Instant now) {
        if (input == null) return now.atZone(TeachingService.ZONE).toLocalDate();
        if (input.getYear() < 2000 || input.getYear() > 2100) throw failure(HttpStatus.BAD_REQUEST, "日期无效");
        return input;
    }

    private static Instant dayStart(LocalDate date) {
        return date.atStartOfDay(TeachingService.ZONE).toInstant();
    }

    private static void requireId(String id) {
        try {
            if (id != null && UUID.fromString(id).toString().equals(id)) return;
        } catch (IllegalArgumentException ignored) { /* Use a uniform response. */ }
        throw failure(HttpStatus.BAD_REQUEST, "记录编号无效");
    }

    private static ResponseStatusException failure(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
