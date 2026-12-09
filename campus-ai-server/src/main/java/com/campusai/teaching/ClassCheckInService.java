package com.campusai.teaching;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.campusai.security.AuthSessionService;
import com.campusai.teaching.CheckInRoundStore.Proof;
import com.campusai.teaching.CheckInRoundStore.Round;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Classroom rounds and attendance share the lesson lock and survive an application restart. */
@Service
public class ClassCheckInService {
    private static final int SECONDS_OPEN = 300;
    public static final int LOCATION_RADIUS_METERS = 20;
    private static final int PREVIOUS_LOCATION_RADIUS_METERS = 100;
    private static final int MAX_SECRET_FAILURES = 5;
    private static final int QR_INTERVAL_SECONDS = 5;
    private static final int QR_VALID_WINDOWS = 2;
    private static final int QR_LOCATION_SECONDS = 35;
    private static final int QR_SCAN_PASS_SECONDS = 18;
    private static final int QR_PROCESSING_SECONDS = 6;
    private static final String SCAN_ID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern SCAN_HEADER = Pattern.compile(
            "(" + SCAN_ID + ")\\.(" + SCAN_ID + ")\\.([A-Za-z0-9_-]{43})");
    private static final Pattern SCAN_PASS = Pattern.compile("scan\\.([0-9]{10})\\.([A-Za-z0-9_-]{43})");
    private static final SecureRandom RANDOM = new SecureRandom();

    public enum Method {
        LOCATION("位置签到"), QR("扫码签到"), PATTERN("手势签到"), PASSWORD("密码签到");

        private final String label;
        Method(String label) { this.label = label; }
        String auditReason() { return "学生" + label; }

        String expiredNotice() {
            return this == QR ? "二维码已过期，请重新扫码" : "签到已结束";
        }
    }

    static final List<String> STUDENT_AUDIT_REASONS = Arrays.stream(Method.values()).map(Method::auditReason).toList();

    public record Position(Double latitude, Double longitude, Double accuracy) {}
    public record Start(Method method, Position position, List<Integer> pattern, String requestId, String previousRoundId,
                        String replaceRoundId, Boolean refreshLocation) {
        public Start(Method method, Position position, List<Integer> pattern) {
            this(method, position, pattern, null, null, null);
        }

        public Start(Method method, Position position, List<Integer> pattern, String requestId, String previousRoundId) {
            this(method, position, pattern, requestId, previousRoundId, null);
        }

        public Start(Method method, Position position, List<Integer> pattern, String requestId, String previousRoundId, String replaceRoundId) {
            this(method, position, pattern, requestId, previousRoundId, replaceRoundId, false);
        }
    }
    public record Submission(String roundId, String token, Position position, List<Integer> pattern, String password) {}
    public record QrLocationRequest(String roundId, String token, String firstToken, String confirmationToken) {
        public QrLocationRequest(String roundId, String token) {
            this(roundId, token, null, null);
        }
    }
    public record QrLocationClaim(String token, Instant expiresAt, Instant serverNow) {}
    public record QrScanPass(String lessonId, String roundId, String token, Instant expiresAt) {}
    private record QrScan(String lessonId, String roundId, String token) {}
    public record QrTiming(Instant startedAt, int intervalSeconds, int validWindows) {}
    public record RoundView(String id, Method method, Instant expiresAt, String token, Instant qrRefreshAt,
                            Instant qrExpiresAt, String password, List<Integer> pattern, boolean requiresLocation,
                            QrTiming qrTiming, Double maxStudentAccuracyMeters, Integer locationRadiusMeters,
                            boolean qrConfirmationRequired) {}
    public record RoundReceipt(String roundId, Method method, int signedCount, Instant endedAt,
                               Boolean locationRequired) {}
    public record TeacherView(String lessonId, String course, String room, Instant endsAt, boolean open,
                              Instant serverNow, int onTime, int unknown, RoundView round, RoundReceipt roundReceipt,
                              boolean codePositionSupported, RoundReceipt requestedRoundReceipt, boolean finalized,
                              int revision, int deviceReviewCount) {}
    public record TeacherStatus(String lessonId, String course, boolean open, int onTime, int unknown, int revision,
                                String activeMethodLabel, boolean roundEnded, boolean finalized,
                                String activeRoundId, int deviceReviewCount,
                                @JsonInclude(JsonInclude.Include.NON_NULL) String deviceReviewFingerprint) {}
    public record TeacherProgress(String lessonId, String course, String className, Instant startsAt, Instant endsAt,
                                  Instant serverNow, boolean active, int pending,
                                  RoundReceipt currentRound, RoundReceipt lastClosedRound, List<String> pendingNames,
                                  int revision) {}
    public record StudentView(String lessonId, String course, String room, Instant endsAt, String status,
                              RoundView round, boolean currentCheckIn, String deviceReviewCode,
                              @JsonInclude(JsonInclude.Include.NON_NULL) Instant deviceReviewExpiresAt,
                              @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean deviceReviewComplete,
                              @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean browserReserved) {
        StudentView withoutDeviceReview() {
            return deviceReviewCode == null && !deviceReviewComplete ? this
                    : new StudentView(lessonId, course, room, endsAt, status, round, currentCheckIn, null, null, false,
                        browserReserved);
        }
    }
    public record StudentDesk(Instant serverNow, List<StudentView> lessons, boolean deviceBlocked,
                              boolean deviceReady, boolean browserVerified, String signingContext, String browserKeyDigest,
                              QrScanPass qrScanPass,
                              @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean otherStudentReviewPending) {
        public StudentDesk withBrowserVerification(String context, String keyDigest) {
            boolean verified = !deviceBlocked && context != null;
            var scopedLessons = verified ? lessons : lessons.stream().map(StudentView::withoutDeviceReview).toList();
            return new StudentDesk(serverNow, scopedLessons, deviceBlocked, verified, verified,
                    verified ? context : null, deviceBlocked ? null : keyDigest, qrScanPass, otherStudentReviewPending);
        }
    }
    public record StudentOpenLesson(String lessonId, String course, String status,
                                    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean browserReserved) {
        public StudentOpenLesson(String lessonId, String course, String status) {
            this(lessonId, course, status, false);
        }
    }
    public record StudentStatus(List<StudentOpenLesson> openLessons, TeachingService.SavedCheckIn latest,
                                TeachingService.RecordedStudentAttendance latestAttendance, boolean deviceBlocked,
                                @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean otherStudentReviewPending) {
        public StudentStatus(List<StudentOpenLesson> openLessons, TeachingService.SavedCheckIn latest) {
            this(openLessons, latest, null, false, false);
        }
    }
    public record Receipt(String lessonId, String status, boolean recorded, boolean currentCheckIn,
                          String deviceReviewCode,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Instant deviceReviewExpiresAt) {
        public Receipt(String lessonId, String status, boolean recorded, boolean currentCheckIn) {
            this(lessonId, status, recorded, currentCheckIn, null, null);
        }
    }
    public enum DeviceReviewChange { ACTIVATE, KEEP, REPLACE }
    public record DeviceReviewRow(String id, String name, String studentNumber, DeviceReviewChange change,
                                  String studentId, Instant expiresAt, Instant serverNow) {}
    public record DeviceReviewLookup(String roundId, String code, String requestId) {}
    public record DeviceReviewDecision(String roundId, String code, DeviceReviewChange change) {}
    public record StudentRecords(LocalDate from, LocalDate to, Instant serverNow, List<TeachingService.StudentCheckInLesson> lessons) {}

    private final TeachingService teaching;
    private final CheckInRoundStore rounds;
    private final AuthSessionService sessions;
    private final CheckInDeviceReviews deviceReviews;

    @Autowired
    public ClassCheckInService(TeachingService teaching, CheckInRoundStore rounds, AuthSessionService sessions,
                               CheckInDeviceReviews deviceReviews) {
        this.teaching = teaching;
        this.rounds = rounds;
        this.sessions = sessions;
        this.deviceReviews = deviceReviews;
    }

    ClassCheckInService(TeachingService teaching, CheckInRoundStore rounds, AuthSessionService sessions) {
        this(teaching, rounds, sessions, null);
    }

    @Scheduled(fixedDelay = 60_000)
    void dropExpiredRounds() {
        Instant now = teaching.checkInTime();
        rounds.dropExpired(now);
        if (deviceReviews != null) deviceReviews.dropOldBrowserLocks(now);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TeacherView teacher(long user, String lessonId) {
        return teacher(user, lessonId, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TeacherView teacher(long user, String lessonId, String roundId) {
        var scope = teaching.checkInScope(user, "TEACHER", lessonId, false);
        Instant now = teaching.checkInTime();
        validateRoundId(roundId);
        Round round = activeRound(scope, now, false);
        var requested = roundId == null ? null : receiptForRound(scope, roundId, now);
        return teacherView(scope, round, round == null ? null : rounds.open(round), now, requested);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TeacherStatus teacherStatus(long user, String lessonId) {
        var scope = teaching.checkInScope(user, "TEACHER", lessonId, false);
        var lesson = scope.lesson();
        Instant now = teaching.checkInTime();
        Round round = activeRound(scope, now, false);
        String activeMethodLabel = round == null || rounds.open(round) == null ? null : round.method().label;
        boolean roundEnded = activeMethodLabel == null && lastClosedReceipt(scope, now) != null;
        var reviewIds = activeMethodLabel != null && deviceReviews != null
                ? deviceReviews.currentRequestIds(round, teaching.rostersEnabled(), now) : List.<String>of();
        // A request can expire and another can arrive without changing the count or the attendance revision.
        String fingerprint = reviewIds.isEmpty() ? null : HexFormat.of().formatHex(hash(String.join("\n", reviewIds)));
        return new TeacherStatus(lesson.id(), lesson.course(), isCheckInOpen(lesson, now),
                lesson.counts().onTime(), lesson.counts().unknown(), lesson.revision(), activeMethodLabel, roundEnded, lesson.finalized(),
                activeMethodLabel == null ? null : round.id(), reviewIds.size(), fingerprint);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TeacherProgress teacherProgress(long user, String lessonId, boolean includePending) {
        var scope = teaching.checkInScope(user, "TEACHER", lessonId, false);
        var lesson = scope.lesson();
        Instant now = teaching.checkInTime();
        Round round = activeRound(scope, now, false);
        boolean active = round != null && rounds.open(round) != null;
        return new TeacherProgress(lesson.id(), lesson.course(), lesson.className(), lesson.startsAt(), lesson.endsAt(),
                now, active, lesson.counts().unknown(),
                active ? rounds.currentReceipt(round) : null, lastClosedReceipt(scope, now),
                includePending ? teaching.checkInPendingNames(user, scope) : List.of(), lesson.revision());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TeacherView start(long user, String lessonId, Start input) {
        var scope = teaching.checkInScope(user, "TEACHER", lessonId, true);
        Instant now = teaching.checkInTime();
        if (scope.authority() == null) throw error(HttpStatus.FORBIDDEN, "任课权限已变化，请刷新后再发起签到");
        if (input == null || input.method == null) throw error(HttpStatus.BAD_REQUEST, "请选择签到方式");
        validateRoundId(input.requestId);
        validateRoundId(input.previousRoundId);
        validateRoundId(input.replaceRoundId);
        boolean replacing = input.replaceRoundId != null;
        boolean refreshingLocation = Boolean.TRUE.equals(input.refreshLocation);
        if (replacing && (input.requestId == null || input.previousRoundId != null || input.replaceRoundId.equals(input.requestId))) {
            throw error(HttpStatus.BAD_REQUEST, "切换签到请求不完整，请重新选择签到方式");
        }
        if (refreshingLocation && (!replacing || input.pattern != null)) {
            throw error(HttpStatus.BAD_REQUEST, "重新定位需要指定当前签到轮次");
        }
        Round existing = activeRound(scope, now, true);
        Proof retained = existing == null ? null : rounds.open(existing);
        if (input.requestId != null) {
            if (!rounds.receiptsReady()) throw error(HttpStatus.SERVICE_UNAVAILABLE, "签到回执暂不可用，请稍后重试");
            var previousAttempt = receiptForRound(scope, input.requestId, now);
            if (previousAttempt != null) return teacherView(scope, existing, retained, now, previousAttempt);
        }
        TeachingService.requireRollCallOpen(scope.lesson(), now);
        if (scope.lesson().finalized()) throw error(HttpStatus.CONFLICT, "本课点名已完成，签到已关闭");
        if (scope.lesson().counts().unknown() == 0) throw error(HttpStatus.CONFLICT, "本课暂无待点名学生");
        if (replacing) {
            if (retained == null || !existing.id().equals(input.replaceRoundId)) {
                throw error(HttpStatus.CONFLICT, "签到轮次已变更，请核对后再切换");
            }
            if (refreshingLocation) {
                if (existing.method() != input.method || retained.center() == null) {
                    throw error(HttpStatus.BAD_REQUEST, "请核对本轮的签到方式和定位状态");
                }
            } else if (existing.method() == input.method) {
                throw error(HttpStatus.BAD_REQUEST, "请选择另一种签到方式");
            }
        } else if (retained != null) {
            if (input.requestId != null) throw error(HttpStatus.CONFLICT, "已有签到进行中");
            if (existing.method() != input.method) throw error(HttpStatus.CONFLICT, "请先结束当前签到");
            if (input.method != Method.LOCATION && (retained.center() != null) != (input.position != null))
                throw error(HttpStatus.CONFLICT, "请先结束本轮再调整定位设置");
            return teacherView(scope, existing, retained, now, null);
        }
        if (input.requestId != null && !replacing) {
            var latest = lastClosedReceipt(scope, now);
            String latestId = latest == null ? null : latest.roundId();
            if (!Objects.equals(latestId, input.previousRoundId))
                throw error(HttpStatus.CONFLICT, "签到轮次已更新，请查看后再发起");
        }
        if (input.position == null) {
            throw error(HttpStatus.BAD_REQUEST, "发起" + input.method.label + "需要教师定位，请刷新签到页后允许定位");
        }
        String id = input.requestId == null ? UUID.randomUUID().toString() : input.requestId;
        Position center = checkedPosition(input.position, LOCATION_RADIUS_METERS, MIN_STUDENT_ACCURACY_HEADROOM_METERS);
        List<Integer> pattern = input.method == Method.PATTERN
                ? refreshingLocation ? retained.pattern() : input.pattern : null;
        byte[] patternHash = input.method == Method.PATTERN ? patternHash(id, pattern) : null;
        byte[] qrKey = input.method == Method.QR ? newQrKey() : null;
        String password = input.method == Method.PASSWORD
                ? refreshingLocation ? retained.password() : String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000))
                : null;
        Instant startedAt = now.truncatedTo(ChronoUnit.MICROS);
        Instant expires = refreshingLocation ? existing.expiresAt() : startedAt.plusSeconds(SECONDS_OPEN);
        if (scope.lesson().endsAt().isBefore(expires)) expires = scope.lesson().endsAt();
        var round = new Round(lessonId, id, scope.school(), user, scope.authority(), lessonSignature(scope.lesson()),
                input.method, startedAt, expires.truncatedTo(ChronoUnit.MICROS), null);
        var proof = new Proof(qrKey, password, center, patternHash, pattern, LOCATION_RADIUS_METERS,
                input.method == Method.QR ? Boolean.TRUE : null);
        try {
            // The lesson lock makes settling the old receipt and opening the replacement one write.
            rounds.store(round, proof);
        } catch (DuplicateKeyException collision) {
            if (input.requestId == null) throw collision;
            throw error(HttpStatus.CONFLICT, "发起编号已使用，请刷新签到状态");
        }
        return teacherView(scope, round, proof, now, input.requestId == null ? null : rounds.currentReceipt(round));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TeacherView end(long user, String lessonId, String roundId) {
        var scope = teaching.checkInScope(user, "TEACHER", lessonId, true);
        Instant now = teaching.checkInTime();
        validateRoundId(roundId);
        Round round = activeRound(scope, now, true);
        if (round != null) {
            if (!round.id().equals(roundId)) throw error(HttpStatus.CONFLICT, "签到已更新，请刷新查看");
            rounds.end(round, now.truncatedTo(ChronoUnit.MICROS));
        }
        var closed = receiptForRound(scope, roundId, now);
        return teacherView(scope, null, null, now, closed != null && closed.endedAt() != null ? closed : null, true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void requireLinkedStudent(long user) {
        teaching.studentCheckInScope(user, teaching.checkInTime(), List.of(), null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StudentDesk student(long user, String deviceDigest) {
        return student(user, deviceDigest, null, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StudentDesk student(long user, String deviceDigest, String sessionId, String scanHeader) {
        return student(user, deviceDigest, sessionId, scanHeader, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StudentDesk student(long user, String deviceDigest, String sessionId, String scanHeader, Instant scanArrival) {
        Instant now = teaching.checkInTime();
        Instant scannedAt = scanArrival != null && !scanArrival.isAfter(now) ? scanArrival : now;
        QrScan scan = sessionId == null ? null : parseQrScan(scanHeader);
        var visible = new ArrayList<StudentView>();
        var open = rounds.openForStudent(user, now);
        var available = teaching.studentCheckInScope(user, now, List.copyOf(open.keySet()), deviceDigest);
        var eligible = available.lessons().stream().filter(scope -> activeRound(open.get(scope.lesson().id()), scope, now)).toList();
        var pending = eligible.stream().filter(scope -> "UNKNOWN".equals(scope.status())).toList();
        boolean canReadReservation = !available.deviceBlocked() && deviceDigest != null && !pending.isEmpty() && deviceReviews != null;
        String student = canReadReservation ? pending.get(0).studentId() : null;
        boolean otherReview = canReadReservation
                && deviceReviews.hasOtherPendingStudent(student, deviceDigest, now, teaching.rostersEnabled());
        boolean blocked = available.deviceBlocked() || otherReview;
        var reservedRounds = canReadReservation && !otherReview
                ? deviceReviews.reservedRounds(student, deviceDigest, pending.stream().map(scope -> open.get(scope.lesson().id()).id()).toList())
                : Set.<String>of();
        QrScanPass scanPass = null;
        for (var scope : eligible) {
            Round round = open.get(scope.lesson().id());
            Proof proof = rounds.open(round);
            if (proof == null) continue;
            var lesson = scope.lesson();
            boolean reserved = reservedRounds.contains(round.id());
            var qrTiming = round.method() == Method.QR
                    ? new QrTiming(round.startedAt(), QR_INTERVAL_SECONDS, QR_VALID_WINDOWS) : null;
            if (scan != null && !blocked && !reserved && "UNKNOWN".equals(scope.status())
                    && qrTiming != null
                    && lesson.id().equals(scan.lessonId()) && round.id().equals(scan.roundId())) {
                scanPass = issueQrScanPass(round, proof, user, scope.studentId(), sessionId, scan, scannedAt);
            }
            Position center = proof.center();
            // Even at zero separation, the two accuracy radii must fit inside the check-in radius.
            Integer radius = center == null ? null : locationRadius(proof);
            var review = deviceReviews != null && !blocked && !reserved && "UNKNOWN".equals(scope.status())
                    ? deviceReviews.ownReview(round, scope.studentId(), user, sessionId, deviceDigest, now) : null;
            visible.add(new StudentView(lesson.id(), lesson.course(), lesson.room(), lesson.endsAt(), scope.status(),
                    new RoundView(round.id(), round.method(), round.expiresAt(), null, null, null, null, null,
                            round.method() != Method.LOCATION && center != null, qrTiming,
                            maxStudentAccuracy(proof), radius, proof.needsQrConfirmation()), scope.currentCheckIn(),
                    review == null ? null : review.code(), review == null ? null : review.expiresAt(),
                    review != null && review.complete(), reserved));
        }
        return new StudentDesk(teaching.checkInTime(), List.copyOf(visible), blocked, deviceDigest != null, false, null, null,
                scanPass, otherReview);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public QrLocationClaim admitQrLocation(long user, String lessonId, String deviceDigest, String sessionId, QrLocationRequest input) {
        if (sessionId == null || sessionId.isBlank()) throw error(HttpStatus.UNAUTHORIZED, "登录已失效，请重新登录");
        Instant receivedAt = teaching.checkInTime();
        var scope = teaching.checkInScope(user, "STUDENT", lessonId, false);
        Instant now = teaching.checkInTime();
        if (!"UNKNOWN".equals(scope.status())) throw error(HttpStatus.CONFLICT, "考勤已登记，请刷新查看");
        Round round = activeRound(scope, now, false);
        if (input == null || round == null || !round.id().equals(input.roundId()) || round.method() != Method.QR)
            throw error(HttpStatus.CONFLICT, "本轮签到已结束");
        if (receivedAt.isBefore(round.startedAt())) throw invalidQr();
        teaching.requireCheckInDeviceAvailable(scope, deviceDigest);
        if (deviceReviews != null) {
            deviceReviews.requireNoOtherPendingStudent(scope.studentId(), deviceDigest, now, teaching.rostersEnabled());
            deviceReviews.requireUnreserved(round.id(), scope.studentId(), deviceDigest);
        }
        Proof proof = rounds.open(round);
        if (proof == null || proof.center() == null) throw error(HttpStatus.CONFLICT, "本轮扫码签到无需定位，请刷新");
        Instant locationDeadline;
        if (proof.needsQrConfirmation()) {
            if (input.token() == null || !input.token().startsWith("scan.")
                    || input.firstToken() == null || input.firstToken().length() != 43
                    || input.confirmationToken() == null) throw qrConfirmationNeeded();
            verifyQrScanPass(round, proof, user, scope.studentId(), sessionId, receivedAt, input.token(), input.firstToken());
            verifyQr(round, proof, receivedAt, input.confirmationToken());
            if (qrTokenWindow(input.confirmationToken()) <= qrTokenWindow(input.firstToken())) throw qrConfirmationNeeded();
            locationDeadline = receivedAt.plusSeconds(QR_LOCATION_SECONDS);
        } else if (input.token() != null && input.token().startsWith("scan.")) {
            Instant scanDeadline = verifyQrScanPass(round, proof, user, scope.studentId(), sessionId, receivedAt,
                    input.token(), null);
            // The location window starts at the accepted scan, not after browser verification.
            locationDeadline = scanDeadline.plusSeconds(QR_LOCATION_SECONDS - QR_SCAN_PASS_SECONDS);
        } else {
            verifyQr(round, proof, receivedAt, input.token());
            locationDeadline = receivedAt.plusSeconds(QR_LOCATION_SECONDS);
        }
        long deadline = Math.min(locationDeadline.getEpochSecond(), round.expiresAt().getEpochSecond());
        Instant expires = Instant.ofEpochSecond(deadline);
        Instant verifiedAt = teaching.checkInTime();
        if (!expires.isAfter(verifiedAt)) throw error(HttpStatus.CONFLICT, "本轮签到已结束");
        String time = Long.toString(deadline);
        String signature = qrLocationSignature(round, proof, user, scope.studentId(), deviceDigest, sessionId, time);
        return new QrLocationClaim(time + "." + signature, expires, verifiedAt);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StudentStatus studentStatus(long user, String deviceDigest) {
        var desk = student(user, deviceDigest);
        var open = desk.lessons().stream()
                .map(lesson -> new StudentOpenLesson(lesson.lessonId(), lesson.course(), lesson.status(), lesson.browserReserved())).toList();
        return new StudentStatus(open, teaching.latestStudentCheckIn(user, desk.serverNow()),
                teaching.recordedStudentAttendance(user, desk.serverNow()), desk.deviceBlocked(), desk.otherStudentReviewPending());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StudentRecords studentRecords(long user, LocalDate from, LocalDate to) {
        Instant now = teaching.checkInTime();
        teaching.studentCheckInScope(user, now, List.of(), null);
        return new StudentRecords(from, to, now, teaching.studentCheckInLessons(user, from, to));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = IncorrectSecret.class)
    public Receipt submit(long user, String lessonId, String deviceDigest, Submission input) {
        return submit(user, lessonId, deviceDigest, null, input);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = IncorrectSecret.class)
    public Receipt submit(long user, String lessonId, String deviceDigest, String sessionId, Submission input) {
        Instant submittedAt = teaching.checkInTime();
        boolean browserLocked = deviceReviews != null && deviceReviews.tryLockBrowser(deviceDigest, submittedAt);
        var scope = teaching.checkInScope(user, "STUDENT", lessonId, true);
        // The login may have ended while this submission was queued for the lesson.
        sessions.requireActiveForWrite(sessionId, user);
        Instant now = teaching.checkInTime();
        if (!"UNKNOWN".equals(scope.status())) {
            boolean currentCheckIn = !scope.lesson().cancelled() && "ON_TIME".equals(scope.status())
                    && teaching.currentStudentCheckIn(scope.school(), user, lessonId, scope.studentId());
            return new Receipt(lessonId, scope.status(), false, currentCheckIn);
        }
        // Keep the expiring round alive until both attendance and its participant receipt commit.
        Round round = activeRound(scope, now, true);
        if (input == null || round == null || !round.id().equals(input.roundId)) {
            throw error(HttpStatus.CONFLICT, "本轮签到已结束");
        }
        if (deviceReviews != null) CheckInDeviceReviews.requireBrowserLock(browserLocked);
        teaching.requireCheckInDeviceAvailable(scope, deviceDigest);
        Proof proof = rounds.open(round);
        if (proof == null) throw error(HttpStatus.CONFLICT, "本轮签到已结束");
        Instant proofExpiry = round.expiresAt();
        switch (round.method()) {
            case LOCATION -> verifyPosition(proof.center(), input.position, locationRadius(proof));
            case QR -> {
                if (submittedAt.isBefore(round.startedAt()))
                    throw error(HttpStatus.CONFLICT, "本轮签到已更新，请重新扫码");
                if (proof.center() == null) {
                    proofExpiry = input.token != null && input.token.startsWith("scan.")
                            ? verifyQrScanPass(round, proof, user, scope.studentId(), sessionId, submittedAt, input.token, null)
                            : verifyQr(round, proof, submittedAt, input.token);
                } else {
                    proofExpiry = verifyQrLocation(round, proof, user, scope.studentId(), deviceDigest, sessionId,
                            submittedAt, input.token);
                    verifyAdditionalPosition(proof, input.position);
                }
                // A timely submission may finish after the QR expires if waiting for the lesson lock.
                Instant processingDeadline = submittedAt.plusSeconds(QR_PROCESSING_SECONDS);
                if (processingDeadline.isAfter(proofExpiry))
                    proofExpiry = processingDeadline.isBefore(round.expiresAt()) ? processingDeadline : round.expiresAt();
            }
            case PATTERN -> {
                verifyAdditionalPosition(proof, input.position);
                verifyAttempt(round, scope.studentId(),
                        MessageDigest.isEqual(proof.patternHash(), patternHash(round.id(), input.pattern)),
                        "手势不一致，请按老师给出的顺序再试");
            }
            case PASSWORD -> {
                if (input.password == null || !input.password.matches("[0-9]{6}"))
                    throw error(HttpStatus.BAD_REQUEST, "请输入老师屏幕上的 6 位签到密码");
                verifyAdditionalPosition(proof, input.position);
                verifyAttempt(round, scope.studentId(), sameToken(proof.password(), input.password), "签到密码不正确");
            }
        }
        if (deviceReviews != null && !deviceReviews.admitted(round, scope.studentId(), user, deviceDigest)) {
            Instant verifiedAt = teaching.checkInTime();
            if (!proofExpiry.isAfter(verifiedAt)) throw error(HttpStatus.CONFLICT, round.method().expiredNotice());
            deviceReviews.requireNoOtherPendingStudent(scope.studentId(),
                    deviceDigest, verifiedAt, teaching.rostersEnabled());
            var code = deviceReviews.request(round, scope.studentId(), user, sessionId, deviceDigest, verifiedAt);
            return new Receipt(lessonId, "UNKNOWN", false, false, code.value(), code.expiresAt());
        }
        var receipt = recordCheckIn(user, scope, deviceDigest, proofExpiry, round);
        teaching.closeCheckInIfNoPending(scope.school(), lessonId);
        return receipt;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<DeviceReviewRow> pendingDevices(long teacher, String lessonId, String roundId) {
        var scope = teaching.checkInScope(teacher, "TEACHER", lessonId, false);
        var round = reviewRound(scope, roundId, false);
        return deviceReviews.visible(round, teaching.rostersEnabled(), teaching.checkInTime());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DeviceReviewRow findPendingDevice(long teacher, String lessonId, DeviceReviewLookup input) {
        requireDeviceReviewCode(input == null ? null : input.code());
        if (input.requestId() != null && !input.requestId().matches(SCAN_ID))
            throw error(HttpStatus.BAD_REQUEST, "设备核验编号无效");
        var scope = teaching.checkInScope(teacher, "TEACHER", lessonId, false);
        var round = reviewRound(scope, input.roundId(), false);
        return deviceReviews.match(round, teacher, input.code(), input.requestId(),
                teaching.rostersEnabled(), teaching.checkInTime());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt approveDevice(long teacher, String lessonId, String requestId, DeviceReviewDecision input) {
        validateRoundId(requestId);
        if (requestId == null) throw error(HttpStatus.BAD_REQUEST, "缺少设备核验编号");
        requireDeviceReviewCode(input == null ? null : input.code());
        var teacherScope = teaching.checkInScope(teacher, "TEACHER", lessonId, false);
        var observed = deviceReviews.pending(reviewRound(teacherScope, input.roundId(), false), requestId);
        if (observed == null || observed.requesterId() == teacher)
            throw error(HttpStatus.NOT_FOUND, "当前没有可处理的设备核验");
        observed.requireFresh(teaching.checkInTime());

        CheckInDeviceReviews.requireBrowserLock(deviceReviews.tryLockBrowser(observed.digest(), teaching.checkInTime()));
        // Keep the student -> roster -> lesson -> round lock order used by submissions.
        var studentScope = teaching.checkInScope(observed.requesterId(), "STUDENT", lessonId, true);
        teacherScope = teaching.checkInScope(teacher, "TEACHER", lessonId, true);
        var round = reviewRound(teacherScope, input.roundId(), true);
        var pending = deviceReviews.pending(round, requestId);
        if (pending == null || pending.requesterId() != observed.requesterId()
                || !pending.digest().equals(observed.digest())
                || !pending.studentId().equals(studentScope.studentId()) || studentScope.school() != round.school()
                || !"UNKNOWN".equals(studentScope.status()))
            throw error(HttpStatus.CONFLICT, "本轮核验状态已变化，请刷新名单");
        if (!sameToken(pending.code(), input.code()))
            throw error(HttpStatus.BAD_REQUEST, "核验码不一致，请当面核对学生页面");
        deviceReviews.requireReviewChange(round.school(), pending, input.change());
        try {
            sessions.requireActiveForWrite(pending.sessionId(), pending.requesterId());
        } catch (com.campusai.exception.UnauthorizedException expired) {
            throw error(HttpStatus.CONFLICT, "学生会话已失效，请让学生重新发起核验");
        }
        pending.requireFresh(teaching.checkInTime());
        var expiry = pending.expiresAt().isBefore(round.expiresAt()) ? pending.expiresAt() : round.expiresAt();
        var receipt = recordCheckIn(pending.requesterId(), studentScope, pending.digest(), expiry, round);
        Instant recordedAt = teaching.checkInTime();
        deviceReviews.approve(round, pending, teacher, recordedAt);
        deviceReviews.recordApproval(round.school(), teacher, CheckInDeviceReviews.ReceiptScope.CLASSROOM,
                lessonId, round.id(), pending, recordedAt);
        teaching.closeCheckInIfNoPending(round.school(), lessonId);
        return receipt;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CheckInDeviceReviews.ApprovalReceipt deviceApprovalReceipt(long teacher, String lessonId, String requestId) {
        validateRoundId(requestId);
        var scope = teaching.checkInScope(teacher, "TEACHER", lessonId, false);
        if (deviceReviews == null) throw error(HttpStatus.SERVICE_UNAVAILABLE, "设备核验回执暂不可用");
        return deviceReviews.approvalReceipt(scope.school(), teacher, CheckInDeviceReviews.ReceiptScope.CLASSROOM,
                lessonId, requestId);
    }

    private static void requireDeviceReviewCode(String code) {
        if (code == null || !code.matches("[0-9]{6}"))
            throw error(HttpStatus.BAD_REQUEST, "请输入学生页面上的 6 位核验码");
    }

    private Round reviewRound(TeachingService.CheckInScope scope, String roundId, boolean lock) {
        validateRoundId(roundId);
        Round round = activeRound(scope, teaching.checkInTime(), lock);
        if (deviceReviews == null || round == null || !round.id().equals(roundId))
            throw error(HttpStatus.CONFLICT, "本轮签到已结束，请刷新核对");
        return round;
    }

    private Receipt recordCheckIn(long user, TeachingService.CheckInScope scope, String digest, Instant expiry, Round round) {
        teaching.recordStudentCheckIn(user, scope, digest, expiry, round.method());
        rounds.recordParticipant(round, scope.studentId());
        return new Receipt(scope.lesson().id(), "ON_TIME", true, true);
    }

    private Round activeRound(TeachingService.CheckInScope scope, Instant now, boolean forUpdate) {
        Round round = rounds.find(scope.school(), scope.lesson().id(), forUpdate);
        return activeRound(round, scope, now) ? round : null;
    }

    private static boolean activeRound(Round round, TeachingService.CheckInScope scope, Instant now) {
        return round != null && round.school() == scope.school() && round.teacher() == scope.teacher()
                && round.authority().equals(scope.authority()) && !now.isBefore(round.startedAt()) && round.expiresAt().isAfter(now)
                && isCheckInOpen(scope.lesson(), now)
                && round.lessonSignature().equals(lessonSignature(scope.lesson()));
    }

    private static boolean isCheckInOpen(TeachingService.Lesson lesson, Instant now) {
        return !lesson.finalized() && TeachingService.isRollCallOpen(lesson, now);
    }

    static String lessonSignature(TeachingService.Lesson lesson) {
        return HexFormat.of().formatHex(hash(lesson.courseId() + "|" + lesson.startsAt() + "|" + lesson.endsAt() + "|" + lesson.room()));
    }

    private TeacherView teacherView(TeachingService.CheckInScope scope, Round round, Proof proof, Instant now,
                                    RoundReceipt requested) {
        return teacherView(scope, round, proof, now, requested, false);
    }

    private TeacherView teacherView(TeachingService.CheckInScope scope, Round round, Proof proof, Instant now,
                                    RoundReceipt requested, boolean onlyRequestedReceipt) {
        var lesson = scope.lesson();
        RoundView view = null;
        if (proof != null) {
            boolean qr = round.method() == Method.QR;
            long window = qrWindow(round, now);
            view = new RoundView(round.id(), round.method(), round.expiresAt(), qr ? qrToken(proof.qrKey(), window) : null,
                    qr ? windowStart(round, window + 1) : null, qr ? qrExpiry(round, window) : null,
                    proof.password(), proof.pattern(), round.method() != Method.LOCATION && proof.center() != null,
                    null, maxStudentAccuracy(proof), proof.center() == null ? null : locationRadius(proof), proof.needsQrConfirmation());
        }
        var receipt = onlyRequestedReceipt ? requested
                : view != null ? rounds.currentReceipt(round) : round == null ? lastClosedReceipt(scope, now) : null;
        return new TeacherView(lesson.id(), lesson.course(), lesson.room(), lesson.endsAt(),
                isCheckInOpen(lesson, now), teaching.checkInTime(), lesson.counts().onTime(), lesson.counts().unknown(),
                view, receipt, true, requested, lesson.finalized(), lesson.revision(),
                view != null && deviceReviews != null ? deviceReviews.count(round, teaching.rostersEnabled(), now) : 0);
    }

    private static void validateRoundId(String roundId) {
        if (roundId != null && !roundId.matches(SCAN_ID)) {
            throw error(HttpStatus.BAD_REQUEST, "签到轮次编号无效");
        }
    }

    private RoundReceipt receiptForRound(TeachingService.CheckInScope scope, String roundId, Instant now) {
        return rounds.receiptForRound(scope.school(), scope.lesson().id(), scope.teacher(), roundId, now);
    }

    private RoundReceipt lastClosedReceipt(TeachingService.CheckInScope scope, Instant now) {
        var lesson = scope.lesson();
        return rounds.latestClosedReceipt(scope.school(), lesson.id(), scope.teacher(), lessonSignature(lesson), now);
    }

    private static byte[] newQrKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static String qrToken(byte[] key, long window) {
        byte[] digest = qrSign(key, ByteBuffer.allocate(Long.BYTES).putLong(window).array());
        // Carry the window in the first byte. The remaining bytes authenticate it.
        digest[0] = (byte) window;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static byte[] qrSign(byte[] key, byte[] input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to sign check-in QR", exception);
        }
    }

    private static String qrLocationSignature(Round round, Proof proof, long user, String student, String device,
                                              String sessionId, String time) {
        String input = String.join("\n", "qr-location.v2", round.id(), Long.toString(user), student, device, sessionId, time);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(qrSign(proof.qrKey(), input.getBytes(StandardCharsets.UTF_8)));
    }

    private static QrScan parseQrScan(String header) {
        if (header == null || header.length() != 117) return null;
        var match = SCAN_HEADER.matcher(header);
        return match.matches() ? new QrScan(match.group(1), match.group(2), match.group(3)) : null;
    }

    private QrScanPass issueQrScanPass(Round round, Proof proof, long user, String student, String sessionId,
                                       QrScan scan, Instant receivedAt) {
        if (receivedAt.isBefore(round.startedAt())) return null;
        try {
            verifyQr(round, proof, receivedAt, scan.token());
        } catch (ResponseStatusException invalidOrExpired) {
            return null;
        }
        long seconds = Math.min(receivedAt.plusSeconds(QR_SCAN_PASS_SECONDS).getEpochSecond(), round.expiresAt().getEpochSecond());
        Instant expiresAt = Instant.ofEpochSecond(seconds);
        if (!expiresAt.isAfter(teaching.checkInTime())) return null;
        String time = Long.toString(seconds);
        String firstToken = proof.needsQrConfirmation() ? scan.token() : null;
        String token = "scan." + time + "." + qrScanSignature(round, proof, user, student, sessionId, time, firstToken);
        return new QrScanPass(scan.lessonId(), scan.roundId(), token, expiresAt);
    }

    private static Instant verifyQrScanPass(Round round, Proof proof, long user, String student, String sessionId,
                                            Instant now, String token, String firstToken) {
        var match = SCAN_PASS.matcher(token);
        if (sessionId == null || !match.matches()
                || !sameToken(qrScanSignature(round, proof, user, student, sessionId, match.group(1), firstToken), match.group(2))) {
            throw invalidQr();
        }
        Instant expiresAt = Instant.ofEpochSecond(Long.parseLong(match.group(1)));
        if (!expiresAt.isAfter(now)) throw error(HttpStatus.BAD_REQUEST, Method.QR.expiredNotice());
        return expiresAt;
    }

    private static String qrScanSignature(Round round, Proof proof, long user, String student, String sessionId,
                                          String time, String firstToken) {
        String input = String.join("\n", "qr-scan.v1", round.id(), Long.toString(user), student, sessionId, time);
        if (firstToken != null) input += "\n" + firstToken;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(qrSign(proof.qrKey(), input.getBytes(StandardCharsets.UTF_8)));
    }

    private static Instant verifyQrLocation(Round round, Proof proof, long user, String student, String device,
                                             String sessionId, Instant now, String token) {
        if (sessionId == null || sessionId.isBlank() || token == null || !token.matches("[0-9]{10}\\.[A-Za-z0-9_-]{43}"))
            throw error(HttpStatus.BAD_REQUEST, "请重新扫码后定位签到");
        String time = token.substring(0, 10);
        if (!sameToken(qrLocationSignature(round, proof, user, student, device, sessionId, time), token.substring(11)))
            throw error(HttpStatus.BAD_REQUEST, "请重新扫码后定位签到");
        Instant deadline = Instant.ofEpochSecond(Long.parseLong(time));
        if (!deadline.isAfter(now)) throw error(HttpStatus.CONFLICT, "定位签到已超时，请重新扫码");
        return deadline;
    }

    private static long qrWindow(Round round, Instant now) {
        return Duration.between(round.startedAt(), now).toSeconds() / QR_INTERVAL_SECONDS;
    }

    private static Instant windowStart(Round round, long window) {
        return round.startedAt().plusSeconds(window * QR_INTERVAL_SECONDS);
    }

    private static Instant qrExpiry(Round round, long window) {
        Instant expires = windowStart(round, window + QR_VALID_WINDOWS);
        return expires.isBefore(round.expiresAt()) ? expires : round.expiresAt();
    }

    private static Instant verifyQr(Round round, Proof proof, Instant now, String token) {
        int window = qrTokenWindow(token);
        if (window > qrWindow(round, now) || !sameToken(qrToken(proof.qrKey(), window), token)) throw invalidQr();
        Instant expires = qrExpiry(round, window);
        if (!expires.isAfter(now)) throw error(HttpStatus.BAD_REQUEST, Method.QR.expiredNotice());
        return expires;
    }

    private static int qrTokenWindow(String token) {
        if (token == null || token.length() != 43) throw invalidQr();
        try {
            return Byte.toUnsignedInt(Base64.getUrlDecoder().decode(token)[0]);
        } catch (IllegalArgumentException exception) {
            throw invalidQr();
        }
    }

    private static ResponseStatusException qrConfirmationNeeded() {
        return error(HttpStatus.BAD_REQUEST, "请在课堂签到页扫描更新后的二维码");
    }

    private static ResponseStatusException invalidQr() {
        return error(HttpStatus.BAD_REQUEST, "二维码无效，请重新扫码");
    }

    private static boolean sameToken(String expected, String token) {
        return token != null && token.length() == expected.length() && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII), token.getBytes(StandardCharsets.UTF_8));
    }

    private static int locationRadius(Proof proof) {
        // Rounds opened before the radius was saved used the previous range.
        return proof.locationRadiusMeters() == null ? PREVIOUS_LOCATION_RADIUS_METERS : proof.locationRadiusMeters();
    }

    private static Double maxStudentAccuracy(Proof proof) {
        return proof.center() == null ? null : locationRadius(proof) - proof.center().accuracy();
    }

    static final int MIN_STUDENT_ACCURACY_HEADROOM_METERS = 3;
    private static Position checkedPosition(Position value, int radius) {
        return checkedPosition(value, radius, 0);
    }

    private static Position checkedPosition(Position value, int radius, int minHeadroom) {
        if (value == null || !inRange(value.latitude, -90, 90) || !inRange(value.longitude, -180, 180)
                || value.accuracy == null || !Double.isFinite(value.accuracy) || value.accuracy <= 0)
            throw error(HttpStatus.BAD_REQUEST, "未获取有效位置，请重新定位");
        int maxAllowed = Math.max(1, radius - minHeadroom);
        if (value.accuracy > maxAllowed || value.accuracy >= radius)
            throw error(HttpStatus.BAD_REQUEST, "当前定位精度不足，请靠近窗边后重试");
        return value;
    }

    private static boolean inRange(Double value, double min, double max) {
        return value != null && Double.isFinite(value) && value >= min && value <= max;
    }

    private static void verifyPosition(Position center, Position input, int radius) {
        Position student = checkedPosition(input, radius);
        double dLat = Math.toRadians(student.latitude - center.latitude);
        double dLng = Math.toRadians(student.longitude - center.longitude);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(center.latitude)) * Math.cos(Math.toRadians(student.latitude))
                * Math.pow(Math.sin(dLng / 2), 2);
        double meters = 12_742_000 * Math.asin(Math.sqrt(Math.min(1, a)));
        // Treat the two reported accuracy radii as the uncertainty of the measured separation.
        double uncertainty = center.accuracy + student.accuracy;
        if (meters - uncertainty > radius)
            throw error(HttpStatus.BAD_REQUEST, "定位显示已超出 " + radius + " 米，请靠近教室后重试");
        if (meters + uncertainty > radius)
            throw error(HttpStatus.BAD_REQUEST, "定位精度不足，暂无法核对 " + radius + " 米范围。请重新定位或请老师点名。");
    }

    private static void verifyAdditionalPosition(Proof proof, Position input) {
        if (proof.center() == null) return;
        try {
            verifyPosition(proof.center(), input, locationRadius(proof));
        } catch (ResponseStatusException invalidPosition) {
            throw error(HttpStatus.UNPROCESSABLE_CONTENT, invalidPosition.getReason());
        }
    }

    private static byte[] patternHash(String id, List<Integer> pattern) {
        if (pattern == null || pattern.size() < 4 || pattern.size() > 9
                || pattern.stream().anyMatch(dot -> dot == null || dot < 1 || dot > 9)
                || new HashSet<>(pattern).size() != pattern.size())
            throw error(HttpStatus.BAD_REQUEST, "请依次连接 4 至 9 个不同的点");
        StringBuilder data = new StringBuilder(id).append(':');
        pattern.forEach(data::append);
        return hash(data.toString());
    }

    private static byte[] hash(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void verifyAttempt(Round round, String studentId, boolean matches, String mismatch) {
        if (rounds.failures(round, studentId) >= MAX_SECRET_FAILURES)
            throw error(HttpStatus.TOO_MANY_REQUESTS, "这轮尝试次数已用完，请找老师登记");
        if (!matches) {
            rounds.addFailure(round, studentId);
            throw new IncorrectSecret(mismatch);
        }
    }

    // Only a rejected credential commits its failure counter. All attendance errors roll back.
    static final class IncorrectSecret extends ResponseStatusException {
        IncorrectSecret(String message) { super(HttpStatus.BAD_REQUEST, message); }
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
