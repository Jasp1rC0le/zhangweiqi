package com.campusai.teaching;

import com.campusai.exception.UnauthorizedException;
import com.campusai.security.AuthSessionService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

@Timeout(10)
class TeachingServiceTest {
    JdbcTemplate db; TeachingService service; TransactionTemplate tx;
    final AuthSessionService sessions = mock(AuthSessionService.class);
    final LocalDate date=LocalDate.of(2026,10,14);
    final String classA=UUID.randomUUID().toString(),classB=UUID.randomUUID().toString(),classC=UUID.randomUUID().toString();
    MutableClock clock;
    static class MutableClock extends Clock {
        Instant value=Instant.parse("2026-10-14T01:00:00Z");
        public Instant instant(){return value;} public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return Clock.fixed(value,zone);}
    }
    @BeforeEach void setup() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:teaching"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        db=new JdbcTemplate(ds); tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,role VARCHAR(16),status INT,nickname VARCHAR(100),username VARCHAR(100))");
        for(int i=1;i<=9;i++) db.update("INSERT INTO users VALUES(?,?,?,?,?,?)",i,i==9?2:1,i==1?"ADMIN":"STUDENT",1,"示例用户"+i,"fixture"+i);
        String schema=Files.readString(Path.of("../deploy/migrations/2026-10-14-teaching-attendance.sql"));
        for(String sql:schema.split(";")) if(!sql.isBlank()) db.execute(sql);
        db.execute("ALTER TABLE teaching_attendance ADD COLUMN current_check_in_audit_id VARCHAR(36) NULL");
        db.execute("CREATE TABLE teaching_check_in_devices(school_id BIGINT,device_digest CHAR(64),student_id VARCHAR(36),bound_at TIMESTAMP,PRIMARY KEY(school_id,device_digest))");
        migration("2026-11-17-teaching-check-in-rounds.sql");
        migration("2026-11-19-teaching-check-in-results.sql");
        db.execute("ALTER TABLE teaching_check_in_round_results ADD COLUMN location_required BOOLEAN NULL");
        clock=new MutableClock(); service=new TeachingService(db,new ObjectMapper(),true,clock);
        create(classA,"示例学院甲","示例班一",List.of(new TeachingService.Member("demo-1","示例学生一",2L),new TeachingService.Member("demo-2","示例学生二",3L)));
        create(classB,"示例学院甲","示例班二",List.of(new TeachingService.Member("demo-3","示例学生三",4L)));
        create(classC,"示例学院乙","示例班三",List.of(new TeachingService.Member("demo-4","示例学生四",null)));
    }
    void migration(String file) throws Exception {
        for (String sql : Files.readString(Path.of("../deploy/migrations", file)).split(";")) {
            if (!sql.isBlank()) db.execute(sql);
        }
    }
    void create(String id,String college,String name,List<TeachingService.Member> members) { tx.execute(s->service.createClass(1,new TeachingService.ClassInput(id,college,name,members))); }
    String course(String clazz,long teacher,String name,List<Integer> weeks) {
        return tx.execute(s->service.createCourse(1,new TeachingService.CourseInput(UUID.randomUUID().toString(),clazz,teacher,name,"示例学期",LocalDate.of(2026,10,12),3,"10:00","11:40",weeks,"示例教室A101")));
    }
    String lesson(String clazz) { course(clazz,5,"示例课程",List.of(1)); return service.lessons(5,"TEACHER",date,date).get(0).id(); }
    int dispatchInTransaction() { Integer added=tx.execute(s->service.dispatchDueNotices()); return added.intValue(); }
    void fail(int code,Runnable call) { assertEquals(code,assertThrows(ResponseStatusException.class,call::run).getStatusCode().value()); }
    private static final ClassCheckInService.Position CHECK_IN_CENTER = new ClassCheckInService.Position(39d, 117d, 10d);

    ClassCheckInService checkIns() {
        return new ClassCheckInService(service, checkInRounds(), sessions);
    }

    private CheckInRoundStore checkInRounds() {
        return new CheckInRoundStore(db, new ObjectMapper(), "isolated classroom key");
    }

    private ClassCheckInService.RoundView seedLegacyQr(ClassCheckInService checkIns, String id) {
        return seedLegacyQr(checkIns, id, null);
    }

    private ClassCheckInService.RoundView seedLegacyQr(ClassCheckInService checkIns, String id,
                                                       ClassCheckInService.Position center) {
        var scope = service.checkInScope(5, "TEACHER", id, true);
        var lesson = scope.lesson();
        Instant opened = clock.instant();
        Instant expires = opened.plusSeconds(300).isBefore(lesson.endsAt()) ? opened.plusSeconds(300) : lesson.endsAt();
        String fields = lesson.courseId() + "|" + lesson.startsAt() + "|" + lesson.endsAt() + "|" + lesson.room();
        String signature;
        try {
            var bytes = fields.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            signature = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException absent) {
            throw new AssertionError(absent);
        }
        var round = new CheckInRoundStore.Round(id, UUID.randomUUID().toString(), scope.school(), 5, scope.authority(),
                signature, ClassCheckInService.Method.QR, opened, expires, null);
        checkInRounds().store(round, new CheckInRoundStore.Proof(new byte[32], null, center, null, null, null, null));
        return checkIns.teacher(5, id).round();
    }

    @Test void expiredLoginCannotWriteAttendanceOrCreateADeviceBinding() {
        String lesson = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var round = tx.execute(status -> checkIns.start(5, lesson,
                new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null))).round();
        var input = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        String device = "b".repeat(64);
        doThrow(new UnauthorizedException("登录会话已失效，请重新登录"))
                .when(sessions).requireActiveForWrite("ended-test-session", 2);

        assertThrows(UnauthorizedException.class, () -> tx.execute(status ->
                checkIns.submit(2, lesson, device, "ended-test-session", input)));
        assertEquals(2, checkIns.teacher(5, lesson).unknown());
        assertEquals(0, checkIns.teacher(5, lesson).roundReceipt().signedCount());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_devices", Integer.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, lesson));

        assertTrue(tx.execute(status -> checkIns.submit(2, lesson, device, "active-test-session", input)).recorded());
        assertThrows(UnauthorizedException.class, () -> tx.execute(status ->
                checkIns.submit(2, lesson, device, "ended-test-session", input)));
        assertEquals(1, checkIns.teacher(5, lesson).roundReceipt().signedCount());
    }
    TeachingService.RollCall marks(int revision,boolean finish,String reason,TeachingService.Mark... marks){return new TeachingService.RollCall(revision,List.of(marks),reason,finish);}
    @Test void confirmingAnUnchangedMarkInvalidatesALateWriteWithoutCreatingAnAttendanceChange() {
        String id = lesson(classA);
        String student = service.detail(2, "STUDENT", id).entries().get(0).studentId();
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var present = new TeachingService.Mark(student, "ON_TIME");
        var first = tx.execute(s -> service.markPage(5, id, marks(0, false, "", present), 0, 50, ""));
        int revision = first.detail().lesson().revision();
        var ordinary = tx.execute(s -> service.markPage(5, id, marks(revision, false, "", present), 0, 50, ""));
        assertEquals(revision, ordinary.detail().lesson().revision());

        var confirmation = new TeachingService.RollCall(revision, List.of(present), "核对最后选择", false, false, true);
        fail(403, () -> tx.execute(s -> service.markPage(2, id, confirmation, 0, 50, "")));
        var confirmed = tx.execute(s -> service.markPage(5, id, confirmation, 0, 50, ""));
        assertEquals(revision + 1, confirmed.detail().lesson().revision());
        fail(409, () -> tx.execute(s -> service.markPage(5, id, marks(revision, false, "先前的点选",
                new TeachingService.Mark(student, "ABSENT")), 0, 50, "")));
        assertEquals("ON_TIME", service.detail(2, "STUDENT", id).entries().get(0).status());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));
    }
    @Test void teacherCanBindMultipleCoursesAndStudentsOnlySeeThemselves() {
        String id=lesson(classA); course(classB,5,"示例课程二",List.of(1));
        assertEquals(2,service.lessons(5,"TEACHER",date,date).size());
        var self=service.detail(2,"STUDENT",id); assertEquals(1,self.entries().size()); assertEquals("demo-1",self.entries().get(0).studentNumber());
        assertEquals(1,self.lesson().counts().total()); assertEquals(2,service.detail(5,"TEACHER",id).entries().size());
        fail(404,()->service.detail(4,"STUDENT",id)); fail(403,()->service.detail(2,"TEACHER",id)); fail(403,()->service.lessons(1,"SECRETARY",date,date));
    }
    @Test void counselorIsClassBoundAndSecretaryCollegeBoundAndRevocationAppliesImmediately() {
        String a=lesson(classA); course(classB,5,"示例课程B",List.of(1)); course(classC,5,"示例课程C",List.of(1));
        service.grant(1,new TeachingService.GrantInput(6L,"COUNSELOR",classA),false);
        service.grant(1,new TeachingService.GrantInput(7L,"SECRETARY","示例学院甲"),false);
        assertEquals(1,service.lessons(6,"COUNSELOR",date,date).size()); assertEquals(2,service.lessons(7,"SECRETARY",date,date).size());
        assertEquals(2,service.detail(6,"COUNSELOR",a).entries().size());
        service.grant(1,new TeachingService.GrantInput(6L,"COUNSELOR",classA),true); fail(403,()->service.detail(6,"COUNSELOR",a));
    }
    @Test void tenantInactiveAccountAndUnapprovedRolesCannotReadOrWrite() {
        String id=lesson(classA);
        fail(403,()->service.createClass(2,new TeachingService.ClassInput(UUID.randomUUID().toString(),"A","B",List.of())));
        fail(400,()->service.grant(1,new TeachingService.GrantInput(9L,"SECRETARY","示例学院甲"),false));
        fail(403,()->service.lessons(9,"TEACHER",date,date));
        db.update("UPDATE users SET status=0 WHERE id=5"); fail(403,()->service.detail(5,"TEACHER",id));
    }
    @Test void attendanceIsManualUnknownDoesNotBecomeAbsenceAndFinalizationRequiresCompletion() {
        String id=lesson(classA); var entries=service.detail(5,"TEACHER",id).entries();
        clock.value=Instant.parse("2026-10-14T02:00:00Z");
        fail(400,()->service.mark(5,id,marks(0,true,"",new TeachingService.Mark(entries.get(0).studentId(),"ON_TIME"))));
        assertEquals(2,service.detail(5,"TEACHER",id).lesson().counts().unknown());
        var saved=tx.execute(s->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(entries.get(0).studentId(),"ON_TIME"))));
        assertEquals(1,saved.lesson().counts().onTime()); assertEquals(1,saved.lesson().counts().unknown()); assertEquals(0,saved.lesson().counts().absent());
        var done=tx.execute(s->service.mark(5,id,marks(1,true,"",new TeachingService.Mark(entries.get(1).studentId(),"LATE"))));
        assertTrue(done.lesson().finalized()); assertEquals(1,done.lesson().counts().late());
    }

    @Test void rosterSnapshotsExposeTheServerTimeAndExactOpeningBoundary() {
        String id = lesson(classA);
        var start = service.detail(5, "TEACHER", id).lesson().startsAt();
        clock.value = start.minusSeconds(301);
        var before = service.detailPage(5, "TEACHER", id, 0, 50, "").detail();
        assertEquals(clock.value, before.serverNow());
        assertEquals(start.minusSeconds(300), before.rollCallOpensAt());
        assertFalse(before.canMark());
        clock.value = before.rollCallOpensAt();
        var open = service.detailPage(5, "TEACHER", id, 0, 50, "").detail();
        assertTrue(open.canMark());
        assertFalse(open.canRecordAbsence());
        clock.value = start;
        assertTrue(service.detail(5, "TEACHER", id).canRecordAbsence());
        clock.value = open.lesson().endsAt();
        assertFalse(service.detail(5, "TEACHER", id).canMark());
    }

    @Test void checkInDeviceEnrollmentRequiresAStudentLinkRegardlessOfAccountRole() {
        var checkIns = checkIns();
        assertDoesNotThrow(() -> checkIns.requireLinkedStudent(2));
        fail(403, () -> checkIns.requireLinkedStudent(1));
        fail(403, () -> checkIns.requireLinkedStudent(5));
        db.update("UPDATE teaching_students SET user_id=1 WHERE class_id=?", classC);
        assertDoesNotThrow(() -> checkIns.requireLinkedStudent(1));
        db.update("UPDATE users SET status=0 WHERE id=2");
        fail(403, () -> checkIns.requireLinkedStudent(2));
        db.update("UPDATE users SET school_id=2 WHERE id=3");
        fail(403, () -> checkIns.requireLinkedStudent(3));
    }

    @Test void checkInBrowserOwnershipIsSharedAcrossSchools() {
        db.update("UPDATE users SET role='ADMIN' WHERE id=9");
        db.update("INSERT INTO users VALUES(10,2,'STUDENT',1,'示例乙校学生','fixture10')");
        tx.executeWithoutResult(ignored -> service.createClass(9, new TeachingService.ClassInput(
                UUID.randomUUID().toString(), "示例乙校学院", "示例乙校班",
                List.of(new TeachingService.Member("other-1", "示例乙校学生", 10L)))));
        String first = db.queryForObject("SELECT id FROM teaching_students WHERE user_id=2", String.class);
        String second = db.queryForObject("SELECT id FROM teaching_students WHERE user_id=10", String.class);
        String digest = "b".repeat(64);

        tx.executeWithoutResult(ignored -> service.claimCheckInDevice(1, first, digest, clock.instant()));
        assertFalse(service.studentCheckInScope(2, clock.instant(), List.of(), digest).deviceBlocked());
        assertTrue(service.studentCheckInScope(10, clock.instant(), List.of(), digest).deviceBlocked());
        fail(409, () -> service.requireCheckInDeviceAvailable(2, second, digest));
        fail(409, () -> tx.executeWithoutResult(ignored -> service.claimCheckInDevice(2, second, digest, clock.instant())));
        tx.executeWithoutResult(ignored -> service.claimCheckInDevice(1, first, digest, clock.instant()));
        assertEquals(List.of(first), db.queryForList(
                "SELECT student_id FROM teaching_check_in_devices WHERE device_digest=?", String.class, digest));
    }

    @Test void classCheckInUsesTheAssignedRosterAndRecordsOneAuditedResult() {
        String id = lesson(classA);
        var checkIns = checkIns();
        var qr = new ClassCheckInService.Start(ClassCheckInService.Method.QR, null, null);
        fail(409, () -> tx.execute(s -> checkIns.start(5, id, qr)));
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        fail(403, () -> tx.execute(s -> checkIns.start(2, id, qr)));
        fail(400, () -> tx.execute(s -> checkIns.start(5, id, qr)));
        assertNull(checkIns.teacher(5, id).round());
        var round = tx.execute(s -> seedLegacyQr(checkIns, id));
        assertEquals(round.id(), tx.execute(s -> checkIns.start(5, id, qr)).round().id());
        var firstRead = checkIns.student(2, null);
        assertFalse(firstRead.deviceReady());
        var studentRound = firstRead.lessons().get(0).round();
        assertNull(studentRound.token());
        var timing = studentRound.qrTiming();
        assertEquals(clock.instant(), timing.startedAt());
        assertEquals(round.qrExpiresAt(), timing.startedAt().plusSeconds((long) timing.intervalSeconds() * timing.validWindows()));
        assertTrue(checkIns.student(4, null).lessons().isEmpty());
        var proof = new ClassCheckInService.Submission(round.id(), round.token(), null, null, null);
        String device = "a".repeat(64);
        var recognized = checkIns.student(3, device);
        assertTrue(recognized.deviceReady());
        assertFalse(recognized.deviceBlocked());
        fail(404, () -> tx.execute(s -> checkIns.submit(4, id, device, proof)));
        var wrong = new ClassCheckInService.Submission(round.id(), "different", null, null, null);
        fail(400, () -> tx.execute(s -> checkIns.submit(2, id, device, wrong)));
        assertTrue(tx.execute(s -> checkIns.submit(2, id, device, proof)).recorded());
        assertFalse(tx.execute(s -> checkIns.submit(2, id, device, proof)).recorded());
        assertFalse(checkIns.student(2, device).deviceBlocked());
        assertFalse(checkIns.student(3, "b".repeat(64)).deviceBlocked());
        var secondStudent = checkIns.student(3, device);
        assertTrue(secondStudent.deviceReady());
        assertTrue(secondStudent.deviceBlocked());
        var chatStatus = checkIns.studentStatus(3, device);
        assertTrue(chatStatus.deviceBlocked());
        assertEquals(List.of(new ClassCheckInService.StudentOpenLesson(id, "示例课程", "UNKNOWN")), chatStatus.openLessons());
        assertNull(chatStatus.latest());
        assertFalse(checkIns.studentStatus(2, device).deviceBlocked());
        assertEquals("UNKNOWN", secondStudent.lessons().get(0).status());
        assertNull(secondStudent.lessons().get(0).round().token());
        fail(409, () -> tx.execute(s -> checkIns.submit(3, id, device, proof)));
        var incomplete = new ClassCheckInService.Submission(round.id(), null, null, null, null);
        fail(409, () -> tx.execute(s -> checkIns.submit(3, id, device, incomplete)));
        assertEquals("UNKNOWN", service.detail(3, "STUDENT", id).entries().get(0).status());
        assertEquals(1, checkIns.teacher(5, id).onTime());
        var teacherStatus = checkIns.teacherStatus(5, id);
        assertEquals(id, teacherStatus.lessonId());
        assertEquals("扫码签到", teacherStatus.activeMethodLabel());
        assertFalse(teacherStatus.roundEnded());
        assertEquals(1, teacherStatus.onTime());
        assertEquals(1, teacherStatus.revision());
        fail(403, () -> checkIns.teacherStatus(3, id));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE actor_id=2 AND reason='学生扫码签到'", Integer.class));
        clock.value = round.expiresAt();
        fail(409, () -> tx.execute(s -> checkIns.submit(3, id, "b".repeat(64), proof)));
        var afterExpiry = checkIns.student(3, device);
        assertTrue(afterExpiry.deviceBlocked());
        assertTrue(afterExpiry.lessons().isEmpty());
    }

    @Test void rosteredCheckInProtectsEnrollmentAndTheWholeRosterBeforeWriting() throws Exception {
        String id = lesson(classA);
        migration("2026-10-15-teaching-rosters.sql");
        service = new TeachingService(db, new ObjectMapper(), true, clock, null, 100, 1000, 0, true);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var round = tx.execute(s -> checkIns.start(5, id, input)).round();
        var submit = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        String device = "a".repeat(64);
        String otherMember = db.queryForObject("SELECT id FROM teaching_students WHERE school_id=1 AND user_id=3", String.class);

        fail(403, () -> tx.execute(s -> checkIns.submit(6, id, device, submit)));
        fail(404, () -> tx.execute(s -> checkIns.submit(4, id, device, submit)));
        db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?", id, otherMember);
        fail(404, () -> tx.execute(s -> checkIns.submit(3, id, device, submit)));
        db.update("DELETE FROM teaching_attendance_scopes WHERE lesson_id=? AND student_id=?", id, otherMember);
        fail(503, () -> tx.execute(s -> checkIns.submit(2, id, device, submit)));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_devices", Integer.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit", Integer.class));

        db.update("""
                INSERT INTO teaching_attendance_scopes(lesson_id,student_id,school_id,admin_class_id,college,source)
                VALUES (?,?,1,?,'示例学院甲','BASELINE_AT_MIGRATION')
                """, id, otherMember, classA);
        var first = tx.execute(s -> checkIns.submit(2, id, device, submit));
        var repeated = tx.execute(s -> checkIns.submit(2, id, device, submit));
        assertTrue(first.recorded());
        assertTrue(first.currentCheckIn());
        assertFalse(repeated.recorded());
        assertTrue(repeated.currentCheckIn());
        fail(409, () -> tx.execute(s -> checkIns.submit(3, id, device, submit)));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit", Integer.class));
        assertEquals(1, checkIns.teacher(5, id).roundReceipt().signedCount());

        db.update("UPDATE teaching_lessons SET cancelled=TRUE WHERE id=?", id);
        var cancelled = tx.execute(s -> checkIns.submit(2, id, device, submit));
        assertFalse(cancelled.recorded());
        assertFalse(cancelled.currentCheckIn());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void studentCheckInWaitsForTheCurrentEnrollmentBinding(boolean rostersEnabled) throws Exception {
        String id = lesson(classA);
        if (rostersEnabled) {
            migration("2026-10-15-teaching-rosters.sql");
            service = new TeachingService(db, new ObjectMapper(), true, clock, null, 100, 1000, 0, true);
        }
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var round = tx.execute(s -> checkIns.start(5, id, start)).round();
        var submission = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        String student = db.queryForObject("SELECT id FROM teaching_students WHERE school_id=1 AND user_id=2", String.class);
        String device = "a".repeat(64);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var pending = tx.execute(s -> {
                service.bindMember(1, student, new TeachingService.AccountBinding(null, 2L));
                var result = worker.submit(() -> tx.execute(checkIn -> checkIns.submit(2, id, device, submission)));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (!result.isDone() && System.nanoTime() < deadline) {
                    int waiting = db.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS "
                            + "WHERE BLOCKER_ID=SESSION_ID()", Integer.class);
                    if (waiting == 1) return result;
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
                return Assertions.fail("The submission did not wait for the in-progress binding change");
            });
            var failure = assertThrows(ExecutionException.class, () -> pending.get(3, TimeUnit.SECONDS));
            var rejected = assertInstanceOf(ResponseStatusException.class, failure.getCause());
            assertEquals(409, rejected.getStatusCode().value());
            assertEquals(0, checkIns.teacher(5, id).roundReceipt().signedCount());
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit", Integer.class));
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_devices", Integer.class));

            assertTrue(tx.execute(s -> checkIns.submit(3, id, device, submission)).recorded());
            assertEquals(1, checkIns.teacher(5, id).roundReceipt().signedCount());
        } finally {
            worker.shutdownNow();
        }
    }

    @Test void studentCheckInStatusReportsOnlyOwnAuditedResultAndItsCurrentAttendance() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        fail(403, () -> checkIns.studentStatus(5, null));
        assertEquals(new ClassCheckInService.StudentStatus(List.of(), null), checkIns.studentStatus(2, null));
        var round = tx.execute(s -> seedLegacyQr(checkIns, id));
        assertEquals(List.of(new ClassCheckInService.StudentOpenLesson(id, "示例课程", "UNKNOWN")),
                checkIns.studentStatus(2, null).openLessons());
        assertTrue(checkIns.studentStatus(4, null).openLessons().isEmpty());
        var proof = new ClassCheckInService.Submission(round.id(), round.token(), null, null, null);
        assertTrue(tx.execute(s -> checkIns.submit(2, id, "a".repeat(64), proof)).recorded());
        tx.execute(s -> checkIns.end(5, id, round.id()));
        var saved = checkIns.studentStatus(2, null);
        assertTrue(saved.openLessons().isEmpty());
        assertEquals(new TeachingService.SavedCheckIn(id, "示例课程", clock.instant(), "ON_TIME", true), saved.latest());
        assertNull(checkIns.studentStatus(3, null).latest());
        var other = service.detail(3, "STUDENT", id).entries().get(0);
        tx.execute(s -> service.mark(5, id, marks(1, false, "", new TeachingService.Mark(other.studentId(), "ON_TIME"))));
        assertNull(checkIns.studentStatus(3, null).latest());
        var own = service.detail(2, "STUDENT", id).entries().get(0);
        tx.execute(s -> service.mark(5, id, marks(2, false, "现场重新核对", new TeachingService.Mark(own.studentId(), "LATE"))));
        assertEquals("LATE", checkIns.studentStatus(2, null).latest().attendanceStatus());
        clock.value = Instant.parse("2026-10-14T16:00:00Z");
        assertNull(checkIns.studentStatus(2, null).latest());
    }

    @Test void markingPresentAgainDoesNotReviveAnEarlierStudentCheckInEvenInTheSameSecond() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        Instant firstSign = clock.value;
        var round = tx.execute(s -> checkIns.start(5, id,
                new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null))).round();
        var submission = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        assertTrue(tx.execute(s -> checkIns.submit(2, id, "b".repeat(64), submission)).recorded());
        var detail = service.detail(2, "STUDENT", id);
        assertTrue(detail.currentCheckIn());
        assertNull(detail.entries().get(0).currentCheckIn());
        var teacherRows = service.detailPage(5, "TEACHER", id, 0, TeachingService.MAX_COURSE_MEMBERS, "").detail().entries();
        assertTrue(teacherRows.get(0).currentCheckIn());
        assertFalse(teacherRows.get(1).currentCheckIn());
        assertTrue(checkIns.student(2, null).lessons().get(0).currentCheckIn());
        assertTrue(checkIns.studentRecords(2, date, date).lessons().get(0).currentCheckIn());
        String studentId = detail.entries().get(0).studentId();
        String originalAudit = db.queryForObject("SELECT current_check_in_audit_id FROM teaching_attendance WHERE lesson_id=? AND student_id=?",
                String.class, id, studentId);
        db.update("UPDATE teaching_attendance SET current_check_in_audit_id=NULL WHERE lesson_id=? AND student_id=?", id, studentId);
        assertTrue(checkIns.studentRecords(2, date, date).lessons().get(0).currentCheckIn(), "Older uncontested audit stays readable");
        assertTrue(service.detail(5, "TEACHER", id).entries().get(0).currentCheckIn());
        tx.execute(s -> service.mark(5, id, marks(1, false, "现场更正", new TeachingService.Mark(studentId, "LATE"))));
        tx.execute(s -> service.mark(5, id, marks(2, false, "再次核对", new TeachingService.Mark(studentId, "ON_TIME"))));

        var current = checkIns.studentStatus(2, null).latest();
        assertEquals("ON_TIME", current.attendanceStatus());
        assertEquals(firstSign, current.recordedAt());
        assertFalse(current.currentCheckIn());
        assertFalse(service.detail(2, "STUDENT", id).currentCheckIn());
        assertFalse(checkIns.student(2, null).lessons().get(0).currentCheckIn());
        assertFalse(service.detail(5, "TEACHER", id).entries().get(0).currentCheckIn());
        var correctedReceipt = tx.execute(s -> checkIns.submit(2, id, "b".repeat(64), submission));
        assertEquals("ON_TIME", correctedReceipt.status());
        assertFalse(correctedReceipt.recorded());
        assertFalse(correctedReceipt.currentCheckIn());
        var historical = checkIns.studentRecords(2, date, date).lessons().get(0);
        assertEquals(firstSign, historical.checkedInAt());
        assertFalse(historical.currentCheckIn());
        assertNull(checkIns.studentRecords(3, date, date).lessons().get(0).checkedInAt());

        tx.execute(s -> service.mark(5, id, marks(3, false, "重新签到", new TeachingService.Mark(studentId, "UNKNOWN"))));
        assertTrue(tx.execute(s -> checkIns.submit(2, id, "b".repeat(64), submission)).recorded());
        var fresh = checkIns.studentRecords(2, date, date).lessons().get(0);
        assertTrue(fresh.currentCheckIn());
        assertTrue(service.detail(5, "TEACHER", id).entries().get(0).currentCheckIn());
        assertEquals(clock.value, fresh.checkedInAt());
        String replacement = db.queryForObject("SELECT current_check_in_audit_id FROM teaching_attendance WHERE lesson_id=? AND student_id=?",
                String.class, id, studentId);
        assertNotNull(replacement);
        assertFalse(replacement.isBlank());
        assertNotEquals(originalAudit, replacement, "Two writes in the same second have distinct evidence");
    }

    @Test void manualAttendanceRemainsReadableWithoutStudentCheckInAndUsesOwnSchoolDay() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        assertNull(checkIns.studentStatus(2, null).latestAttendance());
        var entry = service.detail(2, "STUDENT", id).entries().get(0);
        tx.execute(s -> service.mark(5, id, marks(0, false, "合成现场核对", new TeachingService.Mark(entry.studentId(), "ON_TIME"))));
        var recorded = checkIns.studentStatus(2, null);
        assertNull(recorded.latest(), "Teacher attendance does not fabricate a student check-in receipt");
        assertEquals(new TeachingService.RecordedStudentAttendance(id, "示例课程", Instant.parse("2026-10-14T02:00:00Z"), "ON_TIME"), recorded.latestAttendance());
        assertNull(checkIns.studentStatus(3, null).latestAttendance(), "Another student in the same class stays private");
        assertNull(checkIns.studentStatus(4, null).latestAttendance());
        fail(403, () -> checkIns.studentStatus(5, null));
        tx.execute(s -> service.mark(5, id, marks(1, false, "合成更正", new TeachingService.Mark(entry.studentId(), "LATE"))));
        assertEquals("LATE", checkIns.studentStatus(2, null).latestAttendance().status());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_devices", Integer.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE actor_id=2", Integer.class));
        clock.value = Instant.parse("2026-10-14T01:54:59Z");
        assertNull(checkIns.studentStatus(2, null).latestAttendance(), "Future lessons are not reported as current attendance");
        clock.value = Instant.parse("2026-10-14T04:00:00Z");
        assertEquals("LATE", checkIns.studentStatus(2, null).latestAttendance().status(), "Ended classes remain readable");
        clock.value = Instant.parse("2026-10-14T16:00:00Z");
        assertNull(checkIns.studentStatus(2, null).latestAttendance(), "China midnight starts a new school day");
    }

    @Test void classCheckInRotatesQrAndOnlyTheCurrentRoundCanUseRecentCodes() {
        String id = lesson(classA);
        var checkIns = checkIns();
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.QR, CHECK_IN_CENTER, null);
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var initial = tx.execute(status -> seedLegacyQr(checkIns, id));
        assertEquals(clock.value.plusSeconds(5), initial.qrRefreshAt());
        assertEquals(clock.value.plusSeconds(10), initial.qrExpiresAt());
        var firstProof = new ClassCheckInService.Submission(initial.id(), initial.token(), null, null, null);
        clock.value = initial.qrRefreshAt();
        var updated = checkIns.teacher(5, id).round();
        assertEquals(initial.id(), updated.id());
        assertNotEquals(initial.token(), updated.token());
        assertTrue(tx.execute(status -> checkIns.submit(2, id, "a".repeat(64), firstProof)).recorded());
        clock.value = initial.qrExpiresAt();
        var expired = assertThrows(ResponseStatusException.class,
                () -> tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), firstProof)));
        assertEquals(400, expired.getStatusCode().value());
        assertEquals("二维码已过期，请重新扫码", expired.getReason());
        var altered = new ClassCheckInService.Submission(initial.id(),
                initial.token().substring(0, 6) + (initial.token().charAt(6) == 'a' ? 'b' : 'a') + initial.token().substring(7),
                null, null, null);
        var invalid = assertThrows(ResponseStatusException.class,
                () -> tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), altered)));
        assertEquals(400, invalid.getStatusCode().value());
        assertEquals("二维码无效，请重新扫码", invalid.getReason());
        assertEquals("UNKNOWN", service.detail(3, "STUDENT", id).entries().get(0).status());
        var latest = checkIns.teacher(5, id).round();
        tx.execute(status -> checkIns.end(5, id, latest.id()));
        var replacement = tx.execute(status -> checkIns.start(5, id, start)).round();
        var ended = new ClassCheckInService.Submission(latest.id(), latest.token(), null, null, null);
        fail(409, () -> tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), ended)));
        var firstScan = checkIns.student(3, "b".repeat(64), "fixture-session",
                id + "." + replacement.id() + "." + replacement.token()).qrScanPass();
        clock.value = replacement.qrRefreshAt();
        var refreshed = checkIns.teacher(5, id).round();
        var admission = checkIns.admitQrLocation(3, id, "b".repeat(64), "fixture-session",
                new ClassCheckInService.QrLocationRequest(replacement.id(), firstScan.token(),
                        replacement.token(), refreshed.token()));
        var proof = new ClassCheckInService.Submission(replacement.id(), admission.token(), CHECK_IN_CENTER, null, null);
        assertTrue(tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), "fixture-session", proof)).recorded());
    }

    @Test void timelyOrdinaryScanRemainsUsableOnlyInItsClassroomSessionAfterQrRotation() {
        String id = lesson(classA);
        var checkIns = checkIns();
        String firstDevice = "a".repeat(64);
        String secondDevice = "b".repeat(64);
        String firstSession = "fixture-first-session";
        String secondSession = "fixture-second-session";
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var round = tx.execute(status -> seedLegacyQr(checkIns, id));
        String scanned = id + "." + round.id() + "." + round.token();
        var pass = checkIns.student(2, firstDevice, firstSession, scanned).qrScanPass();
        var secondPass = checkIns.student(3, secondDevice, secondSession, scanned).qrScanPass();
        assertNotNull(pass);
        assertNotNull(secondPass);
        assertEquals(id, pass.lessonId());
        assertEquals(round.id(), pass.roundId());
        assertEquals(clock.value.plusSeconds(18), pass.expiresAt());
        assertEquals("UNKNOWN", service.detail(2, "STUDENT", id).entries().get(0).status());
        assertEquals(0, checkIns.teacher(5, id).roundReceipt().signedCount());

        clock.value = round.qrExpiresAt();
        assertNull(checkIns.student(2, firstDevice, firstSession, scanned).qrScanPass());
        var mark = new ClassCheckInService.Submission(round.id(), pass.token(), null, null, null);
        fail(400, () -> tx.execute(status -> checkIns.submit(2, id, firstDevice, secondSession, mark)));
        assertTrue(tx.execute(status -> checkIns.submit(2, id, firstDevice, firstSession, mark)).recorded());
        assertFalse(tx.execute(status -> checkIns.submit(2, id, firstDevice, firstSession, mark)).recorded());

        clock.value = secondPass.expiresAt();
        var expired = new ClassCheckInService.Submission(round.id(), secondPass.token(), null, null, null);
        fail(400, () -> tx.execute(status -> checkIns.submit(3, id, secondDevice, secondSession, expired)));
        assertEquals("UNKNOWN", service.detail(3, "STUDENT", id).entries().get(0).status());
        assertEquals(1, checkIns.teacher(5, id).roundReceipt().signedCount());
    }

    @Test void aScanReceivedBeforeRotationUsesItsOriginalDeadlineAfterQueueing() {
        String id = lesson(classA);
        var checkIns = checkIns();
        String device = "a".repeat(64);
        String session = "fixture-first-session";
        Instant openedAt = Instant.parse("2026-10-14T02:00:00Z");
        clock.value = openedAt;
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.QR, CHECK_IN_CENTER, null);
        var round = tx.execute(status -> checkIns.start(5, id, input)).round();
        String scan = id + "." + round.id() + "." + round.token();

        Instant arrival = round.qrExpiresAt().minusMillis(120);
        clock.value = round.qrExpiresAt().plusMillis(100);
        assertNull(checkIns.student(2, device, session, scan).qrScanPass());
        assertNull(checkIns.student(2, device, session, scan, openedAt.minusMillis(1)).qrScanPass());
        var pass = checkIns.student(2, device, session, scan, arrival).qrScanPass();
        assertNotNull(pass);
        assertEquals(Instant.ofEpochSecond(arrival.plusSeconds(18).getEpochSecond()), pass.expiresAt());
        assertEquals("UNKNOWN", service.detail(2, "STUDENT", id).entries().get(0).status());

        tx.execute(status -> checkIns.end(5, id, round.id()));
        assertNull(checkIns.student(2, device, session, scan, arrival).qrScanPass());
    }

    @Test void locatedQrRequiresAFreshScanAndBindsTheLocationWindowToStudentAndDevice() {
        String id = lesson(classA);
        var checkIns = checkIns();
        var origin = new ClassCheckInService.Position(39d, 117d, 4d);
        var nearby = new ClassCheckInService.Position(39.00008d, 117d, 4d);
        var uncertain = new ClassCheckInService.Position(39.00016d, 117d, 4d);
        var outside = new ClassCheckInService.Position(39.00032d, 117d, 4d);
        String firstDevice = "a".repeat(64);
        String secondDevice = "b".repeat(64);
        String firstSession = "fixture-first-session";
        String secondSession = "fixture-second-session";
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.QR, origin, null);
        var round = tx.execute(status -> checkIns.start(5, id, input)).round();
        assertTrue(round.requiresLocation());
        var studentRound = checkIns.student(2, firstDevice).lessons().get(0).round();
        assertTrue(studentRound.requiresLocation());
        assertEquals(Integer.valueOf(20), round.locationRadiusMeters());
        assertEquals(Integer.valueOf(20), studentRound.locationRadiusMeters());
        assertEquals(16d, studentRound.maxStudentAccuracyMeters());
        assertNull(studentRound.token());
        assertTrue(studentRound.qrConfirmationRequired());
        String scan = id + "." + round.id() + "." + round.token();
        var first = checkIns.student(2, firstDevice, firstSession, scan).qrScanPass();
        var second = checkIns.student(3, secondDevice, secondSession, scan).qrScanPass();
        assertNotNull(first);
        assertNotNull(second);
        var normalQr = new ClassCheckInService.Start(ClassCheckInService.Method.QR, null, null);
        fail(409, () -> tx.execute(status -> checkIns.start(5, id, normalQr)));
        var single = new ClassCheckInService.QrLocationRequest(round.id(), round.token());
        var rawProof = new ClassCheckInService.Submission(round.id(), round.token(), nearby, null, null);
        fail(400, () -> tx.execute(status -> checkIns.submit(2, id, firstDevice, firstSession, rawProof)));
        fail(401, () -> checkIns.admitQrLocation(2, id, firstDevice, null, single));
        fail(400, () -> checkIns.admitQrLocation(2, id, firstDevice, firstSession, single));
        var repeated = new ClassCheckInService.QrLocationRequest(round.id(), first.token(), round.token(), round.token());
        fail(400, () -> checkIns.admitQrLocation(2, id, firstDevice, firstSession, repeated));
        clock.value = round.qrRefreshAt();
        var refreshed = checkIns.teacher(5, id).round();
        var request = new ClassCheckInService.QrLocationRequest(round.id(), first.token(), round.token(), refreshed.token());
        var secondRequest = new ClassCheckInService.QrLocationRequest(round.id(), second.token(), round.token(), refreshed.token());
        fail(400, () -> checkIns.admitQrLocation(3, id, secondDevice, secondSession, request));
        fail(400, () -> checkIns.admitQrLocation(2, id, firstDevice, firstSession,
                new ClassCheckInService.QrLocationRequest(round.id(), first.token(), refreshed.token(), refreshed.token())));
        var admission = checkIns.admitQrLocation(2, id, firstDevice, firstSession, request);
        var secondAdmission = checkIns.admitQrLocation(3, id, secondDevice, secondSession, secondRequest);
        assertEquals(clock.value.plusSeconds(35), admission.expiresAt());
        clock.value = refreshed.qrExpiresAt();
        fail(400, () -> checkIns.admitQrLocation(3, id, secondDevice, secondSession, secondRequest));
        var accepted = new ClassCheckInService.Submission(round.id(), admission.token(), nearby, null, null);
        fail(400, () -> tx.execute(status -> checkIns.submit(2, id, secondDevice, firstSession, accepted)));
        fail(400, () -> tx.execute(status -> checkIns.submit(3, id, firstDevice, firstSession, accepted)));
        var outOfRange = new ClassCheckInService.Submission(round.id(), admission.token(), outside, null, null);
        var far = assertThrows(ResponseStatusException.class,
                () -> tx.execute(status -> checkIns.submit(2, id, firstDevice, firstSession, outOfRange)));
        assertEquals(422, far.getStatusCode().value());
        assertTrue(far.getReason().contains("定位显示已超出 20 米"));
        var overlapping = new ClassCheckInService.Submission(round.id(), admission.token(), uncertain, null, null);
        var imprecise = assertThrows(ResponseStatusException.class,
                () -> tx.execute(status -> checkIns.submit(2, id, firstDevice, firstSession, overlapping)));
        assertEquals(422, imprecise.getStatusCode().value());
        assertTrue(imprecise.getReason().contains("定位精度不足"));
        assertEquals("UNKNOWN", service.detail(2, "STUDENT", id).entries().get(0).status());
        assertTrue(tx.execute(status -> checkIns.submit(2, id, firstDevice, firstSession, accepted)).recorded());
        clock.value = secondAdmission.expiresAt();
        var expired = new ClassCheckInService.Submission(round.id(), secondAdmission.token(), nearby, null, null);
        var timedOut = assertThrows(ResponseStatusException.class,
                () -> tx.execute(status -> checkIns.submit(3, id, secondDevice, secondSession, expired)));
        assertEquals(409, timedOut.getStatusCode().value());
        assertEquals("定位签到已超时，请重新扫码", timedOut.getReason());
        assertEquals("UNKNOWN", service.detail(3, "STUDENT", id).entries().get(0).status());
        assertEquals(1, checkIns.teacher(5, id).roundReceipt().signedCount());
    }

    @Test void aPreviouslyStoredLocatedRoundKeepsItsOriginalRange() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var center = new ClassCheckInService.Position(39d, 117d, 4d);
        var priorRangePosition = new ClassCheckInService.Position(39.00032d, 117d, 4d);
        var round = tx.execute(status -> seedLegacyQr(checkIns, id, center));
        assertEquals(Integer.valueOf(100), round.locationRadiusMeters());
        String device = "a".repeat(64);
        String session = "fixture-session";
        var studentRound = checkIns.student(2, device).lessons().get(0).round();
        assertEquals(Integer.valueOf(100), studentRound.locationRadiusMeters());
        assertEquals(96d, studentRound.maxStudentAccuracyMeters());
        var admission = checkIns.admitQrLocation(2, id, device, session,
                new ClassCheckInService.QrLocationRequest(round.id(), round.token()));
        var proof = new ClassCheckInService.Submission(round.id(), admission.token(), priorRangePosition, null, null);
        assertTrue(tx.execute(status -> checkIns.submit(2, id, device, session, proof)).recorded());
    }

    @Test void locatedQrContinuesAnAcceptedScanThroughBrowserVerificationWithoutRestartingItsDeadline() {
        String id = lesson(classA);
        var checkIns = checkIns();
        var center = new ClassCheckInService.Position(39d, 117d, 10d);
        String device = "a".repeat(64);
        String session = "fixture-location-session";
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var round = tx.execute(status -> seedLegacyQr(checkIns, id, center));
        Instant scannedAt = round.qrExpiresAt().minusSeconds(2);
        clock.value = scannedAt;
        String header = id + "." + round.id() + "." + round.token();
        var pass = checkIns.student(2, device, session, header).qrScanPass();
        assertNotNull(pass);
        assertEquals(scannedAt.plusSeconds(18), pass.expiresAt());
        assertEquals(0, checkIns.teacher(5, id).roundReceipt().signedCount());

        clock.value = round.qrExpiresAt().plusSeconds(1);
        assertNull(checkIns.student(2, device, session, header).qrScanPass());
        var raw = new ClassCheckInService.QrLocationRequest(round.id(), round.token());
        var request = new ClassCheckInService.QrLocationRequest(round.id(), pass.token());
        fail(400, () -> checkIns.admitQrLocation(2, id, device, session, raw));
        fail(400, () -> checkIns.admitQrLocation(2, id, device, "another-session", request));
        fail(400, () -> checkIns.admitQrLocation(3, id, "b".repeat(64), session, request));
        var withoutLocationClaim = new ClassCheckInService.Submission(round.id(), pass.token(), center, null, null);
        fail(400, () -> tx.execute(status -> checkIns.submit(2, id, device, session, withoutLocationClaim)));
        var admission = checkIns.admitQrLocation(2, id, device, session, request);
        assertEquals(clock.value, admission.serverNow());
        assertEquals(scannedAt.plusSeconds(35), admission.expiresAt());

        clock.value = pass.expiresAt();
        fail(400, () -> checkIns.admitQrLocation(2, id, device, session, request));
        var located = new ClassCheckInService.Submission(round.id(), admission.token(), center, null, null);
        var newLogin = assertThrows(ResponseStatusException.class, () ->
                tx.execute(status -> checkIns.submit(2, id, device, "replacement-session", located)));
        assertEquals(400, newLogin.getStatusCode().value());
        assertEquals("请重新扫码后定位签到", newLogin.getReason());
        assertEquals("UNKNOWN", service.detail(2, "STUDENT", id).entries().get(0).status());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_devices", Integer.class));
        assertEquals(0, checkIns.teacher(5, id).roundReceipt().signedCount());

        assertTrue(tx.execute(status -> checkIns.submit(2, id, device, session, located)).recorded());
        assertFalse(tx.execute(status -> checkIns.submit(2, id, device, session, located)).recorded());
        var readback = tx.execute(status -> checkIns.submit(2, id, device, "replacement-session", located));
        assertFalse(readback.recorded());
        assertTrue(readback.currentCheckIn());
        assertEquals(1, checkIns.teacher(5, id).roundReceipt().signedCount());
    }

    @Test void classCheckInPasswordIsPrivateAndAttemptsStayWithTheStudent() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var round = tx.execute(status -> checkIns.start(5, id, start)).round();
        assertTrue(round.password().matches("[0-9]{6}"));
        assertNull(checkIns.student(2, null).lessons().get(0).round().password());
        var correct = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        String incorrect = round.password().equals("000000") ? "000001" : "000000";
        var wrong = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, incorrect);
        for (int index = 0; index < 5; index++) {
            String device = String.valueOf(index).repeat(64);
            tx.executeWithoutResult(status -> assertThrows(ClassCheckInService.IncorrectSecret.class,
                    () -> checkIns.submit(2, id, device, wrong)));
        }
        fail(429, () -> tx.execute(status -> checkIns.submit(2, id, "a".repeat(64), correct)));
        assertTrue(tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), correct)).recorded());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE reason='学生密码签到'", Integer.class));
    }

    @Test void newPasswordAndGestureRoundsRequireAnAccurateNearbyPositionAndTheSecret() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var center = new ClassCheckInService.Position(39d, 117d, 10d);
        var distant = new ClassCheckInService.Position(39.003d, 117d, 10d);
        var ambiguous = new ClassCheckInService.Position(39.0008d, 117d, 10d);
        for (var method : List.of(ClassCheckInService.Method.PASSWORD, ClassCheckInService.Method.PATTERN)) {
            boolean gesture = method == ClassCheckInService.Method.PATTERN;
            long actor = gesture ? 3L : 2L;
            String browser = (gesture ? "b" : "a").repeat(64);
            var pattern = gesture ? List.of(1, 2, 5, 9) : null;
            fail(400, () -> tx.execute(s -> checkIns.start(5, id, new ClassCheckInService.Start(method, null, pattern))));
            var opened = tx.execute(s -> checkIns.start(5, id, new ClassCheckInService.Start(method, center, pattern)));
            assertTrue(opened.codePositionSupported());
            var round = opened.round();
            assertTrue(round.requiresLocation());
            var studentRound = checkIns.student(actor, browser).lessons().get(0).round();
            assertTrue(studentRound.requiresLocation());
            assertNull(studentRound.password());
            assertNull(studentRound.pattern());
            fail(409, () -> tx.execute(s -> checkIns.start(5, id, new ClassCheckInService.Start(method, null, pattern))));
            for (var position : java.util.Arrays.asList(null, distant, ambiguous)) {
                fail(422, () -> tx.execute(s -> checkIns.submit(actor, id, browser,
                        new ClassCheckInService.Submission(round.id(), null, position, pattern, round.password()))));
            }
            var wrongPattern = gesture ? List.of(1, 2, 5, 8) : null;
            String wrongPassword = gesture ? null : "000000".equals(round.password()) ? "111111" : "000000";
            var invalidAtDistance = new ClassCheckInService.Submission(round.id(), null, distant, wrongPattern, wrongPassword);
            for (int i = 0; i < 5; i++)
                fail(422, () -> tx.execute(s -> checkIns.submit(actor, id, browser, invalidAtDistance)));
            assertEquals(0, checkIns.teacher(5, id).roundReceipt().signedCount());
            assertEquals("UNKNOWN", service.detail(actor, "STUDENT", id).entries().get(0).status());
            var valid = new ClassCheckInService.Submission(round.id(), null, center, pattern, round.password());
            assertTrue(tx.execute(s -> checkIns.submit(actor, id, browser, valid)).recorded());
            assertFalse(tx.execute(s -> checkIns.submit(actor, id, browser, valid)).recorded());
            assertEquals(1, tx.execute(s -> checkIns.end(5, id, round.id())).roundReceipt().signedCount());
        }
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));
    }

    @Test void restoredTeacherIdentityRequiresANewRound() throws Exception {
        String id = lesson(classA);
        for (String sql : Files.readString(Path.of("../deploy/migrations/2026-10-15-teaching-identities.sql")).split(";")) {
            if (!sql.isBlank()) db.execute(sql);
        }
        var identities = new TeachingIdentityService(db, true, clock);
        var identity = tx.execute(status -> identities.apply(5L, new TeachingIdentityService.Apply("TEACHER", 0)));
        tx.execute(status -> identities.review(1, identity.id(), new TeachingIdentityService.Review(1, "APPROVE", "")));
        service = new TeachingService(db, new ObjectMapper(), true, clock, identities);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var round = tx.execute(status -> checkIns.start(5, id, start)).round();
        var proof = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        assertTrue(tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), proof)).recorded());
        tx.execute(status -> identities.review(1, identity.id(), new TeachingIdentityService.Review(2, "REVOKE", "测试撤销")));
        assertTrue(checkIns.student(2, null).lessons().isEmpty());
        fail(409, () -> tx.execute(status -> checkIns.submit(2, id, "a".repeat(64), proof)));
        tx.execute(status -> identities.review(1, identity.id(), new TeachingIdentityService.Review(3, "RESTORE", "测试恢复")));
        assertNull(checkIns.teacher(5, id).round());
        fail(409, () -> tx.execute(status -> checkIns.submit(2, id, "a".repeat(64), proof)));
        clock.value = clock.value.plusSeconds(10);
        assertNotEquals(round.id(), tx.execute(status -> checkIns.start(5, id, start)).round().id());
        assertEquals(new ClassCheckInService.RoundReceipt(round.id(), start.method(), 1, clock.value, true),
                checkIns.teacherProgress(5, id, false).lastClosedRound());
    }

    @Test void classCheckInValidatesPositionAndPatternAndNeverOverridesAStatus() {
        String id = lesson(classA);
        var checkIns = checkIns();
        var center = new ClassCheckInService.Position(39d, 117d, 10d);
        var distant = new ClassCheckInService.Position(39.003d, 117d, 10d);
        var lowAccuracy = new ClassCheckInService.Position(39d, 117d, 250d);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var geo = new ClassCheckInService.Start(ClassCheckInService.Method.LOCATION, center, null);
        var round = tx.execute(s -> checkIns.start(5, id, geo)).round();
        String device = "a".repeat(64);
        fail(400, () -> tx.execute(s -> checkIns.submit(2, id, device, new ClassCheckInService.Submission(round.id(), null, distant, null, null))));
        fail(400, () -> tx.execute(s -> checkIns.submit(2, id, device, new ClassCheckInService.Submission(round.id(), null, lowAccuracy, null, null))));
        assertTrue(tx.execute(s -> checkIns.submit(2, id, device, new ClassCheckInService.Submission(round.id(), null, center, null, null))).recorded());
        tx.execute(s -> checkIns.end(5, id, round.id()));
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.PATTERN, CHECK_IN_CENTER, List.of(1, 2, 5, 9));
        var gesture = tx.execute(s -> checkIns.start(5, id, start)).round();
        fail(409, () -> tx.execute(s -> checkIns.end(5, id, round.id())));
        var incorrect = new ClassCheckInService.Submission(gesture.id(), null, CHECK_IN_CENTER, List.of(1, 2, 5, 8), null);
        fail(400, () -> tx.execute(s -> checkIns.submit(3, id, "b".repeat(64), incorrect)));
        String student = service.detail(3, "STUDENT", id).entries().get(0).studentId();
        tx.execute(s -> service.mark(5, id, marks(1, false, "", new TeachingService.Mark(student, "LATE"))));
        var correct = new ClassCheckInService.Submission(gesture.id(), null, CHECK_IN_CENTER, start.pattern(), null);
        var receipt = tx.execute(s -> checkIns.submit(3, id, device, correct));
        assertEquals("LATE", receipt.status());
        assertFalse(receipt.recorded());
        assertFalse(receipt.currentCheckIn());
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));
    }

    @Test void teacherCanReopenTheEncryptedGestureWithoutDisclosingItToStudents() {
        String id = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var pattern = new ArrayList<>(List.of(1, 5, 9, 8));
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.PATTERN, CHECK_IN_CENTER, pattern);
        var checkIns = checkIns();
        var opened = tx.execute(s -> checkIns.start(5, id, input)).round();
        assertEquals(pattern, opened.pattern());
        assertThrows(UnsupportedOperationException.class, () -> opened.pattern().clear());
        pattern.clear();
        var freshService = checkIns();
        assertEquals(List.of(1, 5, 9, 8), freshService.teacher(5, id).round().pattern());
        assertNull(freshService.student(2, null).lessons().get(0).round().pattern());
        assertTrue(freshService.student(4, null).lessons().isEmpty());
        assertThrows(ResponseStatusException.class, () -> freshService.teacher(6, id));
        var sealed = db.queryForObject("SELECT proof FROM teaching_check_in_rounds WHERE lesson_id=?", byte[].class, id);
        assertFalse(new String(sealed, java.nio.charset.StandardCharsets.ISO_8859_1).contains("\"pattern\""));
        var submission = new ClassCheckInService.Submission(opened.id(), null, CHECK_IN_CENTER, List.of(1, 5, 9, 8), null);
        assertTrue(tx.execute(s -> freshService.submit(2, id, "b".repeat(64), submission)).recorded());
        assertFalse(tx.execute(s -> freshService.submit(2, id, "b".repeat(64), submission)).recorded());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));
    }

    @Test void savedRoundProofsWithoutAVisualGestureRemainReadable() {
        var json = new ObjectMapper();
        var legacy = json.readValue("{\"qrKey\":null,\"password\":\"012345\",\"center\":null,\"patternHash\":null}",
                CheckInRoundStore.Proof.class);
        assertEquals("012345", legacy.password());
        assertNull(legacy.pattern());
    }

    @Test void roundReceiptsPreserveTheVerificationRequirementAndLeaveOlderRowsUnknown() {
        String id = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var center = new ClassCheckInService.Position(39d, 117d, 10d);
        var protectedRound = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, center, null);
        db.execute("ALTER TABLE teaching_check_in_round_results DROP COLUMN location_required");
        var legacy = tx.execute(s -> checkIns.start(5, id, protectedRound));
        assertTrue(legacy.round().requiresLocation());
        assertNull(legacy.roundReceipt().locationRequired());
        tx.execute(s -> checkIns.end(5, id, legacy.round().id()));

        db.execute("ALTER TABLE teaching_check_in_round_results ADD COLUMN location_required BOOLEAN NULL");
        assertNull(checkIns.teacherProgress(5, id, false).lastClosedRound().locationRequired());
        var opened = tx.execute(s -> checkIns.start(5, id, protectedRound));
        assertEquals(Boolean.TRUE, opened.roundReceipt().locationRequired());
        assertEquals(0, opened.roundReceipt().signedCount());
        var round = opened.round();
        var submitted = new ClassCheckInService.Submission(round.id(), null, center, null, round.password());
        assertTrue(tx.execute(s -> checkIns.submit(2, id, "a".repeat(64), submitted)).recorded());
        assertEquals(1, checkIns.teacherProgress(5, id, false).currentRound().signedCount());

        clock.value = round.expiresAt();
        checkIns.dropExpiredRounds();
        var result = checkIns().teacherProgress(5, id, false).lastClosedRound();
        assertEquals(round.id(), result.roundId());
        assertEquals(Boolean.TRUE, result.locationRequired());
        assertEquals(1, result.signedCount());
        assertEquals(round.expiresAt(), result.endedAt());
    }

    @Test void teacherRosterRevisionChangesWhenPendingStudentsChangeButCountStaysTheSame() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var first = service.detail(2, "STUDENT", id).entries().get(0);
        var second = service.detail(3, "STUDENT", id).entries().get(0);
        var opened = tx.execute(t -> checkIns.start(5, id,
                new ClassCheckInService.Start(ClassCheckInService.Method.QR, CHECK_IN_CENTER, null)));
        tx.execute(t -> service.mark(5, id, marks(opened.revision(), false, "现场核对",
                new TeachingService.Mark(first.studentId(), "ON_TIME"))));
        var before = checkIns.teacherProgress(5, id, true);
        assertEquals(1, before.pending());
        assertEquals(List.of(second.name()), before.pendingNames());

        tx.execute(t -> service.mark(5, id, marks(before.revision(), false, "重新核对出席",
                new TeachingService.Mark(first.studentId(), "UNKNOWN"),
                new TeachingService.Mark(second.studentId(), "ON_TIME"))));

        var after = checkIns.teacherProgress(5, id, true);
        assertEquals(before.currentRound().roundId(), after.currentRound().roundId());
        assertEquals(before.pending(), after.pending());
        assertEquals(List.of(first.name()), after.pendingNames());
        assertEquals(before.revision() + 1, after.revision());
        assertEquals(after.revision(), checkIns.teacher(5, id).revision());
        assertEquals(after.revision(), checkIns.teacherStatus(5, id).revision());
    }

    @Test void roundReceiptCountsDistinctCommittedStudentsAndSurvivesCloseAndExpiry() {
        String roster = UUID.randomUUID().toString();
        create(roster, "合成学院", "合成签到账班", List.of(
                new TeachingService.Member("demo-6", "合成教师登记学生", 6L),
                new TeachingService.Member("demo-7", "合成自主签到学生", 7L),
                new TeachingService.Member("demo-8", "合成尚待点名学生", 8L)));
        String id = lesson(roster);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        String manual = service.detail(6, "STUDENT", id).entries().get(0).studentId();
        String signing = service.detail(7, "STUDENT", id).entries().get(0).studentId();
        tx.execute(s -> service.mark(5, id, marks(0, false, "", new TeachingService.Mark(manual, "ON_TIME"))));
        var password = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var opened = tx.execute(s -> checkIns.start(5, id, password));
        var round = opened.round();
        assertEquals(new ClassCheckInService.RoundReceipt(round.id(), password.method(), 0, null, true), opened.roundReceipt());
        assertEquals(1, opened.onTime());
        var running = checkIns.teacherProgress(5, id, true);
        assertEquals(opened.roundReceipt(), running.currentRound());
        assertNull(running.lastClosedRound());
        assertEquals(2, running.pending());
        assertEquals(List.of("合成自主签到学生", "合成尚待点名学生"), running.pendingNames());
        assertEquals(List.of(), checkIns.teacherProgress(5, id, false).pendingNames());
        fail(403, () -> checkIns.teacherProgress(7, id, true));

        var submission = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        String device = "b".repeat(64);
        tx.executeWithoutResult(s -> {
            assertTrue(checkIns.submit(7, id, device, submission).recorded());
            s.setRollbackOnly();
        });
        assertEquals(0, checkIns.teacher(5, id).roundReceipt().signedCount());
        assertEquals(1, checkIns.teacher(5, id).onTime());
        assertTrue(tx.execute(s -> checkIns.submit(7, id, device, submission)).recorded());
        assertFalse(tx.execute(s -> checkIns.submit(7, id, device, submission)).recorded());
        assertEquals(1, checkIns.teacher(5, id).roundReceipt().signedCount());
        assertEquals(2, checkIns.teacher(5, id).onTime());

        int revision = service.detail(5, "TEACHER", id).lesson().revision();
        tx.execute(s -> service.mark(5, id, marks(revision, false, "现场重新核对", new TeachingService.Mark(signing, "UNKNOWN"))));
        assertTrue(tx.execute(s -> checkIns.submit(7, id, device, submission)).recorded());
        assertEquals(1, checkIns.teacher(5, id).roundReceipt().signedCount());

        clock.value = clock.value.plusSeconds(9);
        var closed = tx.execute(s -> checkIns.end(5, id, round.id()));
        assertNull(closed.round());
        assertEquals(new ClassCheckInService.RoundReceipt(round.id(), password.method(), 1, clock.value, true), closed.roundReceipt());
        assertEquals(closed.roundReceipt(), checkIns().teacher(5, id).roundReceipt());
        assertTrue(checkIns().teacherStatus(5, id).roundEnded());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_round_participants", Integer.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_rounds", Integer.class));

        var reopened = tx.execute(s -> checkIns.start(5, id, password));
        assertFalse(checkIns.teacherStatus(5, id).roundEnded());
        assertEquals(0, reopened.roundReceipt().signedCount());
        assertEquals(2, reopened.onTime());
        var nextProgress = checkIns.teacherProgress(5, id, true);
        assertEquals(reopened.roundReceipt(), nextProgress.currentRound());
        assertEquals(closed.roundReceipt(), nextProgress.lastClosedRound());
        assertEquals(1, nextProgress.pending());
        clock.value = reopened.round().expiresAt();
        checkIns.dropExpiredRounds();
        var expired = checkIns().teacher(5, id);
        assertNull(expired.round());
        assertTrue(checkIns().teacherStatus(5, id).roundEnded());
        assertEquals(new ClassCheckInService.RoundReceipt(reopened.round().id(), password.method(), 0, clock.value, true), expired.roundReceipt());
        assertEquals(1, db.queryForObject("SELECT signed_count FROM teaching_check_in_round_results WHERE round_id=?",
                Integer.class, round.id()));
    }

    @Test void coversOlderInFlightRoundsWithoutInventingTheirReceiptCounts() throws Exception {
        String id = lesson(classA);
        db.execute("DROP TABLE teaching_check_in_round_participants");
        db.execute("DROP TABLE teaching_check_in_round_results");
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var password = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var opened = tx.execute(s -> checkIns.start(5, id, password));
        migration("2026-11-19-teaching-check-in-results.sql");
        assertNull(checkIns.teacher(5, id).roundReceipt());
        var progress = checkIns.teacherProgress(5, id, false);
        assertTrue(progress.active());
        assertNull(progress.currentRound());
        assertNull(progress.lastClosedRound());
        var submission = new ClassCheckInService.Submission(opened.round().id(), null, CHECK_IN_CENTER, null, opened.round().password());
        assertTrue(tx.execute(s -> checkIns.submit(2, id, "c".repeat(64), submission)).recorded());
        var closed = tx.execute(s -> checkIns.end(5, id, opened.round().id()));
        assertEquals(1, closed.onTime());
        assertNull(closed.roundReceipt());
    }

    @Test void completingAttendanceClosesTheRoundWithoutErasingItsCommittedCount() {
        String id = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        String requestId = UUID.randomUUID().toString();
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null, requestId, null);
        var round = tx.execute(s -> checkIns.start(5, id, input)).round();
        var submission = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        assertTrue(tx.execute(s -> checkIns.submit(2, id, "b".repeat(64), submission)).recorded());
        var open = service.detail(5, "TEACHER", id);
        String pending = open.entries().stream().filter(row -> row.status().equals("UNKNOWN")).findFirst().orElseThrow().studentId();
        fail(400, () -> tx.execute(s -> service.mark(5, id, marks(open.lesson().revision(), true, ""))));
        assertEquals(round.id(), checkIns.teacher(5, id).round().id());

        clock.value = clock.value.plusSeconds(16);
        var finished = tx.execute(s -> service.mark(5, id, marks(open.lesson().revision(), true, "",
                new TeachingService.Mark(pending, "ON_TIME"))));
        assertTrue(finished.lesson().finalized());
        assertTrue(finished.canMark());
        var closed = checkIns.teacher(5, id);
        assertFalse(closed.open());
        assertNull(closed.round());
        assertEquals(new ClassCheckInService.RoundReceipt(round.id(), input.method(), 1, clock.value, true), closed.roundReceipt());
        assertTrue(checkIns.teacherStatus(5, id).finalized());
        assertFalse(checkIns.teacherProgress(5, id, false).active());
        assertTrue(checkIns.student(2, null).lessons().isEmpty());
        assertEquals(closed.roundReceipt(), tx.execute(s -> checkIns.start(5, id, input)).requestedRoundReceipt());
        fail(409, () -> tx.execute(s -> checkIns.start(5, id, new ClassCheckInService.Start(input.method(), null, null))));

        var corrected = tx.execute(s -> service.mark(5, id, marks(finished.lesson().revision(), false, "现场核对",
                new TeachingService.Mark(pending, "UNKNOWN"))));
        assertFalse(corrected.lesson().finalized());
        fail(409, () -> tx.execute(s -> checkIns.submit(3, id, "c".repeat(64), submission)));
        assertNull(checkIns.teacher(5, id).round());
        var next = new ClassCheckInService.Start(input.method(), CHECK_IN_CENTER, null, UUID.randomUUID().toString(), round.id());
        assertNotEquals(round.id(), tx.execute(s -> checkIns.start(5, id, next)).round().id());
    }

    @Test void finalStudentCheckInSettlesTheRoundAndPreservesItsExactReceipt() {
        String id = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null,
                UUID.randomUUID().toString(), null);
        var opened = tx.execute(s -> checkIns.start(5, id, input)).round();
        var proof = new ClassCheckInService.Submission(opened.id(), null, CHECK_IN_CENTER, null, opened.password());

        assertTrue(tx.execute(s -> checkIns.submit(2, id, "b".repeat(64), proof)).recorded());
        assertEquals(opened.id(), checkIns.teacher(5, id).round().id());
        clock.value = clock.value.plusSeconds(7);
        assertTrue(tx.execute(s -> checkIns.submit(3, id, "c".repeat(64), proof)).recorded());

        var expected = new ClassCheckInService.RoundReceipt(opened.id(), input.method(), 2, clock.value, true);
        var closed = checkIns.teacher(5, id);
        assertNull(closed.round());
        assertFalse(closed.finalized());
        assertEquals(0, closed.unknown());
        assertEquals(expected, closed.roundReceipt());
        assertEquals(expected, tx.execute(s -> checkIns.start(5, id, input)).requestedRoundReceipt());
        assertEquals(expected, tx.execute(s -> checkIns.end(5, id, opened.id())).roundReceipt());
        assertFalse(tx.execute(s -> checkIns.submit(3, id, "c".repeat(64), proof)).recorded());
        assertEquals(expected, checkIns.teacherProgress(5, id, false).lastClosedRound());
        assertTrue(checkIns.studentStatus(3, "c".repeat(64)).latest().currentCheckIn());
        var extra = new ClassCheckInService.Start(input.method(), null, null, UUID.randomUUID().toString(), opened.id());
        fail(409, () -> tx.execute(s -> checkIns.start(5, id, extra)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"WITHDRAW", "TRANSFER", "LEAVE"})
    void removingTheLastPendingStudentClosesTheRoundWithItsReceipt(String action) throws Exception {
        String classId = UUID.randomUUID().toString();
        create(classId, "合成学院", "合成签到班", List.of(
                new TeachingService.Member("demo-6", "合成已签到", 6L),
                new TeachingService.Member("demo-7", "合成待签到甲", 7L),
                new TeachingService.Member("demo-8", "合成待签到乙", 8L)));
        migration("2026-10-15-teaching-rosters.sql");
        migration("2026-10-15-teaching-lifecycle.sql");
        service = new TeachingService(db, new ObjectMapper(), true, clock, null, 100, 1000, 0, true, true);
        String courseId = course(classId, 5, "合成签到课", List.of(1, 2));
        var lesson = service.lessons(5, "TEACHER", date, date).get(0);
        var lifecycle = new TeachingLifecycleService(db, service, clock);
        var checkIns = checkIns();
        clock.value = lesson.startsAt().minusSeconds(90);
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null,
                UUID.randomUUID().toString(), null);
        var round = tx.execute(s -> checkIns.start(5, lesson.id(), start)).round();
        var proof = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        assertTrue(tx.execute(s -> checkIns.submit(6, lesson.id(), "a".repeat(64), proof)).recorded());
        String first = service.detail(7, "STUDENT", lesson.id()).entries().get(0).studentId();
        String last = service.detail(8, "STUDENT", lesson.id()).entries().get(0).studentId();
        var firstChange = new TeachingLifecycleService.Transition(UUID.randomUUID().toString(), 0,
                classId, action, classB, "合成名单变更");
        var lastChange = new TeachingLifecycleService.Transition(UUID.randomUUID().toString(), 0,
                classId, action, classB, "合成名单变更");
        tx.executeWithoutResult(s -> removePendingStudent(courseId, first, 0, firstChange, lifecycle));

        var stillOpen = checkIns.teacherProgress(5, lesson.id(), true);
        assertEquals(1, stillOpen.pending());
        assertEquals(round.id(), stillOpen.currentRound().roundId());
        assertNull(stillOpen.lastClosedRound());

        clock.value = clock.value.plusSeconds(3);
        tx.executeWithoutResult(s -> {
            removePendingStudent(courseId, last, 1, lastChange, lifecycle);
            s.setRollbackOnly();
        });
        assertEquals(stillOpen.currentRound(), checkIns.teacherProgress(5, lesson.id(), true).currentRound());
        tx.executeWithoutResult(s -> removePendingStudent(courseId, last, 1, lastChange, lifecycle));

        var done = checkIns.teacherProgress(5, lesson.id(), true);
        var expected = new ClassCheckInService.RoundReceipt(round.id(), start.method(), 1, clock.value, true);
        assertEquals(0, done.pending());
        assertNull(done.currentRound());
        assertEquals(expected, done.lastClosedRound());
        assertNull(checkIns.teacher(5, lesson.id()).round());
        assertEquals(expected, checkIns.teacher(5, lesson.id(), round.id()).requestedRoundReceipt());
        assertTrue(checkIns.studentStatus(6, "a".repeat(64)).latest().currentCheckIn());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?",
                Integer.class, lesson.id()));

        if ("LEAVE".equals(action)) {
            var restore = new TeachingLifecycleService.Transition(UUID.randomUUID().toString(), 1,
                    classId, "RESTORE", classId, "合成复学核对");
            tx.execute(s -> lifecycle.transition(1, last, restore));
            var restored = checkIns.teacherProgress(5, lesson.id(), true);
            assertNull(restored.currentRound());
            assertEquals(1, restored.pending());
            assertEquals(expected, restored.lastClosedRound());
        }
    }

    private void removePendingStudent(String courseId, String student, int rosterRevision,
                                      TeachingLifecycleService.Transition change, TeachingLifecycleService lifecycle) {
        if ("WITHDRAW".equals(change.action())) {
            service.withdrawMember(1, courseId, student, new TeachingService.WithdrawInput(rosterRevision, change.reason()));
        } else {
            lifecycle.transition(1, student, change);
        }
    }

    @Test void markingAttendanceCompleteAndClosingTheRoundRollbackTogether() {
        String id = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.QR, CHECK_IN_CENTER, null);
        var opened = tx.execute(s -> checkIns.start(5, id, input));
        var rows = service.detail(5, "TEACHER", id).entries().stream()
                .map(row -> new TeachingService.Mark(row.studentId(), "ON_TIME")).toArray(TeachingService.Mark[]::new);
        tx.executeWithoutResult(status -> {
            assertTrue(service.mark(5, id, marks(0, true, "", rows)).lesson().finalized());
            assertNull(checkIns.teacher(5, id).round());
            status.setRollbackOnly();
        });
        assertEquals(2, service.detail(5, "TEACHER", id).lesson().counts().unknown());
        var restored = checkIns.teacher(5, id);
        assertEquals(opened.round().id(), restored.round().id());
        assertNull(restored.roundReceipt().endedAt());
    }

    @Test void retryingTheSameStartAfterExpiryKeepsTheOriginalRoundReceipt() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        String requestId = UUID.randomUUID().toString();
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.QR, CHECK_IN_CENTER, null, requestId, null);

        var opened = tx.execute(status -> checkIns.start(5, id, start));
        assertEquals(requestId, opened.round().id());
        assertEquals(opened.roundReceipt(), opened.requestedRoundReceipt());
        clock.value = opened.round().expiresAt();
        checkIns.dropExpiredRounds();
        var retried = tx.execute(status -> checkIns().start(5, id, start));

        assertNull(retried.round());
        assertEquals(requestId, retried.requestedRoundReceipt().roundId());
        assertEquals(clock.value, retried.requestedRoundReceipt().endedAt());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_round_results WHERE lesson_id=?", Integer.class, id));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_rounds WHERE lesson_id=?", Integer.class, id));
    }

    @Test void requestReceiptsStayScopedToTheirRoundWhenAnotherRoundHasRun() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString();
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null, first, null);
        var opened = tx.execute(status -> checkIns.start(5, id, start));
        assertEquals(first, tx.execute(status -> checkIns.start(5, id, start)).round().id());
        assertTrue(tx.execute(status -> checkIns.submit(2, id, "a".repeat(64),
                new ClassCheckInService.Submission(first, null, CHECK_IN_CENTER, null, opened.round().password()))).recorded());
        var firstReceipt = tx.execute(status -> checkIns.end(5, id, first)).roundReceipt();
        assertEquals(1, firstReceipt.signedCount());

        var stale = new ClassCheckInService.Start(ClassCheckInService.Method.QR, null, null, second, null);
        fail(409, () -> tx.execute(status -> checkIns.start(5, id, stale)));
        var next = new ClassCheckInService.Start(ClassCheckInService.Method.QR, CHECK_IN_CENTER, null, second, first);
        assertEquals(second, tx.execute(status -> checkIns.start(5, id, next)).round().id());
        var read = checkIns.teacher(5, id, first);
        assertEquals(second, read.round().id());
        assertEquals(firstReceipt, read.requestedRoundReceipt());
        fail(403, () -> checkIns.teacher(2, id, first));
        fail(409, () -> tx.execute(status -> checkIns.end(5, id, first)));
        tx.execute(status -> checkIns.end(5, id, second));
        assertEquals(second, checkIns.teacher(5, id).roundReceipt().roundId());
        assertEquals(firstReceipt, tx.execute(status -> checkIns.end(5, id, first)).roundReceipt());
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_round_results WHERE lesson_id=?", Integer.class, id));
    }

    @Test void switchingTheActiveMethodKeepsAttendanceAndBothRoundReceipts() {
        String lessonId = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        String originalId = UUID.randomUUID().toString(), replacementId = UUID.randomUUID().toString();
        var initial = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null, originalId, null);
        var original = tx.execute(status -> checkIns.start(5, lessonId, initial)).round();
        var signed = new ClassCheckInService.Submission(originalId, null, CHECK_IN_CENTER, null, original.password());
        assertTrue(tx.execute(status -> checkIns.submit(2, lessonId, "a".repeat(64), signed)).recorded());

        clock.value = clock.value.plusSeconds(30);
        var replacement = new ClassCheckInService.Start(ClassCheckInService.Method.PATTERN, CHECK_IN_CENTER,
                List.of(1, 2, 5, 9), replacementId, null, originalId);
        var noLocation = new ClassCheckInService.Start(replacement.method(), null, replacement.pattern(), replacementId, null, originalId);
        fail(400, () -> tx.execute(status -> checkIns.start(5, lessonId, noLocation)));
        fail(403, () -> tx.execute(status -> checkIns.start(2, lessonId, replacement)));
        assertEquals(originalId, checkIns.teacher(5, lessonId).round().id());
        assertEquals(1, checkIns.teacher(5, lessonId).roundReceipt().signedCount());

        var switched = tx.execute(status -> checkIns.start(5, lessonId, replacement));
        assertEquals(replacementId, switched.round().id());
        assertEquals(replacement.method(), switched.round().method());
        assertTrue(switched.round().requiresLocation());
        assertEquals(1, switched.onTime());
        assertEquals(1, switched.unknown());
        assertEquals(0, switched.requestedRoundReceipt().signedCount());
        assertEquals(new ClassCheckInService.RoundReceipt(originalId, initial.method(), 1, clock.value, true),
                checkIns.teacher(5, lessonId, originalId).requestedRoundReceipt());
        assertEquals(switched.requestedRoundReceipt(),
                tx.execute(status -> checkIns.start(5, lessonId, replacement)).requestedRoundReceipt());

        var outdated = new ClassCheckInService.Start(ClassCheckInService.Method.LOCATION, CHECK_IN_CENTER, null,
                UUID.randomUUID().toString(), null, originalId);
        fail(409, () -> tx.execute(status -> checkIns.start(5, lessonId, outdated)));
        assertEquals(replacementId, checkIns.teacher(5, lessonId).round().id());
        var remainingStudent = new ClassCheckInService.Submission(replacementId, null, CHECK_IN_CENTER, replacement.pattern(), null);
        assertTrue(tx.execute(status -> checkIns.submit(3, lessonId, "b".repeat(64), remainingStudent)).recorded());
        var completed = checkIns.teacher(5, lessonId, replacementId);
        assertEquals(2, completed.onTime());
        assertNull(completed.round());
        assertEquals(1, completed.requestedRoundReceipt().signedCount());
    }

    @Test void refreshingLocationKeepsTheMethodDeadlinePatternAndRecordedAttendance() {
        String id = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var method = ClassCheckInService.Method.PATTERN;
        var pattern = List.of(1, 2, 5, 9);
        var freshPosition = new ClassCheckInService.Position(39d, 117d, 4d);
        var initial = new ObjectMapper().readValue("""
                {"method":"PATTERN","position":{"latitude":39,"longitude":117,"accuracy":16},
                 "pattern":[1,2,5,9],"requestId":"%s"}
                """.formatted(UUID.randomUUID()), ClassCheckInService.Start.class);
        assertNull(initial.refreshLocation());
        var original = tx.execute(status -> checkIns.start(5, id, initial)).round();
        assertEquals(4d, original.maxStudentAccuracyMeters());
        var firstStudent = new ClassCheckInService.Submission(original.id(), null, freshPosition, pattern, null);
        assertTrue(tx.execute(status -> checkIns.submit(2, id, "a".repeat(64), firstStudent)).recorded());

        clock.value = clock.value.plusSeconds(30);
        String newId = UUID.randomUUID().toString();
        var ordinarySwitch = new ClassCheckInService.Start(method, freshPosition, pattern, newId, null, original.id());
        fail(400, () -> tx.execute(status -> checkIns.start(5, id, ordinarySwitch)));
        var missingPosition = new ClassCheckInService.Start(method, null, null, newId, null, original.id(), true);
        fail(400, () -> tx.execute(status -> checkIns.start(5, id, missingPosition)));
        assertEquals(original.id(), checkIns.teacher(5, id).round().id());

        var refresh = new ClassCheckInService.Start(method, freshPosition, null, newId, null, original.id(), true);
        fail(403, () -> tx.execute(status -> checkIns.start(2, id, refresh)));
        var updated = tx.execute(status -> checkIns.start(5, id, refresh));
        assertEquals(newId, updated.round().id());
        assertEquals(method, updated.round().method());
        assertEquals(original.expiresAt(), updated.round().expiresAt());
        assertEquals(16d, updated.round().maxStudentAccuracyMeters());
        assertEquals(pattern, updated.round().pattern());
        assertEquals(1, updated.onTime());
        assertEquals(1, checkIns.teacher(5, id, original.id()).requestedRoundReceipt().signedCount());
        assertEquals(updated.requestedRoundReceipt(), tx.execute(status -> checkIns.start(5, id, refresh)).requestedRoundReceipt());

        fail(409, () -> tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), firstStudent)));
        var secondStudent = new ClassCheckInService.Submission(newId, null, freshPosition, pattern, null);
        assertTrue(tx.execute(status -> checkIns.submit(3, id, "b".repeat(64), secondStudent)).recorded());
    }

    @Test void refreshingQrPublishesNewProofUntilTheSameDeadline() {
        String id = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var method = ClassCheckInService.Method.QR;
        var start = new ClassCheckInService.Start(method, CHECK_IN_CENTER, null, UUID.randomUUID().toString(), null);
        var original = tx.execute(status -> checkIns.start(5, id, start)).round();
        clock.value = clock.value.plusSeconds(8);
        var refresh = new ClassCheckInService.Start(method, CHECK_IN_CENTER, null, UUID.randomUUID().toString(),
                null, original.id(), true);
        var updated = tx.execute(status -> checkIns.start(5, id, refresh)).round();
        assertEquals(original.expiresAt(), updated.expiresAt());
        assertEquals(original.qrConfirmationRequired(), updated.qrConfirmationRequired());
        assertNotEquals(original.token(), updated.token());
    }

    @Test void checkInRoundAndAttemptsSurviveAServiceRestartAndExpireTogether() {
        String id = lesson(classA);
        var original = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00.123456789Z");
        var input = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var round = tx.execute(status -> original.start(5, id, input)).round();
        String incorrect = round.password().equals("000000") ? "000001" : "000000";
        var rejected = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, incorrect);
        for (int i = 0; i < 5; i++) {
            tx.executeWithoutResult(status -> assertThrows(ClassCheckInService.IncorrectSecret.class,
                    () -> original.submit(2, id, "a".repeat(64), rejected)));
        }
        var restarted = checkIns();
        assertEquals(round, restarted.teacher(5, id).round());
        assertNull(restarted.student(2, null).lessons().get(0).round().password());
        var stored = db.queryForObject("SELECT proof FROM teaching_check_in_rounds WHERE lesson_id=?", byte[].class, id);
        assertFalse(new String(stored, java.nio.charset.StandardCharsets.ISO_8859_1).contains(round.password()));
        var valid = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password());
        fail(429, () -> tx.execute(status -> restarted.submit(2, id, "a".repeat(64), valid)));
        assertTrue(tx.execute(status -> restarted.submit(3, id, "b".repeat(64), valid)).recorded());
        assertFalse(tx.execute(status -> restarted.submit(3, id, "b".repeat(64), valid)).recorded());
        clock.value = round.expiresAt();
        assertNull(restarted.teacher(5, id).round());
        restarted.dropExpiredRounds();
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_rounds", Integer.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_attempts", Integer.class));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE reason='学生密码签到'", Integer.class));
    }

    @Test void changedRoomInvalidatesTheOldProofAndNewRoundHasNoOldAttempts() {
        String id = lesson(classA);
        var checkIns = checkIns();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var start = new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null);
        var round = tx.execute(status -> checkIns.start(5, id, start)).round();
        String wrong = round.password().equals("000000") ? "000001" : "000000";
        tx.executeWithoutResult(status -> assertThrows(ClassCheckInService.IncorrectSecret.class,
                () -> checkIns.submit(2, id, "a".repeat(64), new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, wrong))));
        db.update("UPDATE teaching_courses SET room=? WHERE id=(SELECT course_id FROM teaching_lessons WHERE id=?)", "合成换教室", id);
        assertNull(checkIns.teacher(5, id).round());
        assertTrue(checkIns.student(2, null).lessons().isEmpty());
        fail(409, () -> tx.execute(status -> checkIns.submit(2, id, "a".repeat(64),
                new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password()))));
        assertNotEquals(round.id(), tx.execute(status -> checkIns.start(5, id, start)).round().id());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_attempts", Integer.class));
    }

    @Test void bulkAttendanceIsAtomicAcrossRosterPagesAndPreservesRecordedStatuses() {
        String id = lesson(classA);
        String student = service.detail(2, "STUDENT", id).entries().get(0).studentId();
        for (int i = 0; i < 305; i++) {
            String member = UUID.randomUUID().toString(), number = "synthetic-bulk-" + i;
            db.update("INSERT INTO teaching_students(id,school_id,class_id,student_number,name) VALUES(?,1,?,?,?)", member, classA, number, "示例学生");
            db.update("INSERT INTO teaching_attendance(lesson_id,student_id,student_number,student_name,status) VALUES(?,?,?,?,?)",
                    id, member, number, "示例学生", i == 0 ? "EXCUSED" : "UNKNOWN");
        }
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        tx.execute(s -> service.markPage(5, id, marks(0, false, "", new TeachingService.Mark(student, "ABSENT")), 0, 25, ""));
        var preview = service.previewBulkAttendance(5, id, classA);
        assertEquals(305, preview.count());
        assertEquals(new TeachingService.Counts(305, 0, 0, 1, 1, 0), preview.breakdown());
        fail(403, () -> service.previewBulkAttendance(2, id, classA));
        fail(404, () -> service.previewBulkAttendance(5, id, classB));
        var stale = new TeachingService.BulkAttendanceInput(preview.revision(), preview.classId(), preview.count() - 1);
        fail(409, () -> tx.execute(s -> service.recordBulkAttendance(5, id, stale)));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));
        var input = new TeachingService.BulkAttendanceInput(preview.revision(), preview.classId(), preview.count());
        assertEquals(305, tx.execute(s -> service.recordBulkAttendance(5, id, input)).count());
        fail(409, () -> tx.execute(s -> service.recordBulkAttendance(5, id, input)));
        var counts = service.detailPage(5, "TEACHER", id, 0, 25, "").detail().lesson().counts();
        assertEquals(1, counts.excused());
        assertEquals(1, counts.absent());
        assertEquals(0, counts.unknown());
        assertEquals(305, counts.onTime());
        assertEquals(306, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));
    }
    @Test void committedBulkReceiptIsReadOnlyAndReplayingItDoesNotAddAttendanceWrites() throws Exception {
        migration("2026-11-20-teaching-bulk-attendance-receipts.sql");
        String id = lesson(classA);
        String requestId = UUID.randomUUID().toString();
        clock.value = Instant.parse("2026-10-14T02:00:00Z");
        var preview = service.previewBulkAttendance(5, id, classA);
        var attempt = new TeachingService.BulkAttendanceInput(preview.revision(), classA, preview.count(), requestId);
        fail(404, () -> service.bulkAttendanceReceipt(5, id, requestId));
        var saved = tx.execute(status -> service.recordBulkAttendance(5, id, attempt));
        assertEquals(saved, service.bulkAttendanceReceipt(5, id, requestId));
        assertEquals(saved, service.bulkAttendanceReceipt(5, id, requestId, true));
        assertNull(saved.breakdown());
        fail(403, () -> service.bulkAttendanceReceipt(2, id, requestId));
        var mismatched = new TeachingService.BulkAttendanceInput(preview.revision(), null, preview.count(), requestId);
        fail(409, () -> tx.execute(status -> service.recordBulkAttendance(5, id, mismatched)));
        migration("2026-11-22-teaching-bulk-attendance-undo.sql");
        fail(409, () -> tx.execute(status -> service.undoBulkAttendance(5, id, requestId)));
        clock.value = Instant.parse("2026-10-14T03:45:00Z");
        fail(410, () -> service.bulkAttendanceReceipt(5, id, UUID.randomUUID().toString()));
        fail(410, () -> service.bulkAttendanceReceipt(5, id, requestId, true));
        assertEquals(saved, service.bulkAttendanceReceipt(5, id, requestId));
        assertEquals(saved, tx.execute(status -> service.recordBulkAttendance(5, id, attempt)));
        assertEquals(saved.revision(), service.detail(5, "TEACHER", id).lesson().revision());
        assertEquals(saved.count(), db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));
    }

    @Test void bulkWritesPreserveFreshClassroomDeviceReviewsAndAllowRevokedSessionsToBeRechecked() throws Exception {
        migration("2026-11-20-teaching-bulk-attendance-receipts.sql");
        db.execute("ALTER TABLE teaching_bulk_attendance_receipts ADD COLUMN preview_revision INT NULL");
        db.execute("ALTER TABLE teaching_bulk_attendance_receipts ADD COLUMN scope_fingerprint CHAR(64) NULL");
        db.execute("""
                CREATE TABLE teaching_check_in_device_reviews(round_id VARCHAR(36),student_id VARCHAR(36),request_id VARCHAR(36),
                    requester_id BIGINT,session_id VARCHAR(36),device_digest VARCHAR(64),review_code VARCHAR(6),requested_at TIMESTAMP(6))
                """);
        db.execute("CREATE TABLE auth_sessions(id VARCHAR(36),user_id BIGINT,expires_at TIMESTAMP,revoked_at TIMESTAMP)");
        db.execute("CREATE TABLE teaching_check_in_active_devices(school_id BIGINT,student_id VARCHAR(36),"
                + "verified_user_id BIGINT,device_digest VARCHAR(64))");
        String id = lesson(classA);
        String student = service.detail(2, "STUDENT", id).entries().get(0).studentId();
        var checkIns = new ClassCheckInService(service, checkInRounds(), sessions, new CheckInDeviceReviews(db));
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var round = tx.execute(s -> checkIns.start(5, id,
                new ClassCheckInService.Start(ClassCheckInService.Method.LOCATION, CHECK_IN_CENTER, null))).round();
        var before = service.previewBulkAttendance(5, id, classA);
        assertEquals(2, before.count());
        String session = UUID.randomUUID().toString();
        db.update("INSERT INTO auth_sessions VALUES(?,2,?,NULL)", session, java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
        var submission = new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, null);
        fail(503, () -> tx.execute(s -> checkIns.submit(2, id, "a".repeat(64), session, submission)));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_device_reviews", Integer.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_devices", Integer.class));
        assertEquals("UNKNOWN", service.detail(2, "STUDENT", id).entries().get(0).status());
        db.execute("CREATE TABLE teaching_check_in_review_browser_locks (device_digest CHAR(64) PRIMARY KEY,touched_at TIMESTAMP(6))");
        var waiting = tx.execute(s -> checkIns.submit(2, id, "a".repeat(64), session, submission));
        assertNotNull(waiting.deviceReviewCode());
        assertFalse(waiting.recorded());
        assertEquals(round.expiresAt(), waiting.deviceReviewExpiresAt());
        var pending = checkIns.student(2, "a".repeat(64), session, null).lessons().get(0);
        assertEquals(waiting.deviceReviewCode(), pending.deviceReviewCode());
        assertEquals(waiting.deviceReviewExpiresAt(), pending.deviceReviewExpiresAt());

        var preview = service.previewBulkAttendance(5, id, classA);
        assertEquals(before.revision(), preview.revision(), "Requesting a review does not edit the attendance roster");
        assertEquals(1, preview.count());
        assertEquals(1, preview.deviceReviewCount());
        assertEquals(2, preview.breakdown().unknown());
        assertNotEquals(before.scopeFingerprint(), preview.scopeFingerprint());
        var entries = service.detail(5, "TEACHER", id).entries();
        assertEquals(List.of(student), entries.stream().filter(TeachingService.Entry::deviceReviewPending)
                .map(TeachingService.Entry::studentId).toList());
        assertFalse(service.detail(2, "STUDENT", id).entries().get(0).deviceReviewPending());

        var stale = new TeachingService.BulkAttendanceInput(before.revision(), classA, before.count(),
                UUID.randomUUID().toString(), before.scopeFingerprint());
        fail(409, () -> tx.execute(s -> service.recordBulkAttendance(5, id, stale)));
        var filteredPage = new TeachingService.RollCall(before.revision(),
                List.of(new TeachingService.Mark(student, "ON_TIME")), "本页批量登记", false, true);
        fail(409, () -> tx.execute(s -> service.markPage(5, id, filteredPage, 0, 50, "")));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, id));

        var attempt = new TeachingService.BulkAttendanceInput(preview.revision(), classA, preview.count(),
                UUID.randomUUID().toString(), preview.scopeFingerprint());
        assertEquals(1, tx.execute(s -> service.recordBulkAttendance(5, id, attempt)).count());
        assertEquals("UNKNOWN", service.detail(2, "STUDENT", id).entries().get(0).status());
        assertEquals("ON_TIME", service.detail(3, "STUDENT", id).entries().get(0).status());
        assertEquals(round.id(), checkIns.teacher(5, id).round().id());
        var allHeld = service.previewBulkAttendance(5, id, classA);
        assertEquals(0, allHeld.count());
        assertEquals(1, allHeld.deviceReviewCount());

        db.update("UPDATE auth_sessions SET revoked_at=NOW() WHERE id=?", session);
        var released = service.previewBulkAttendance(5, id, classA);
        assertEquals(1, released.count());
        assertEquals(0, released.deviceReviewCount());
    }

    @Test void undoRestoresOnlyTheStudentsInThisBatchAndCanBeReadAfterClass() throws Exception {
        migration("2026-11-20-teaching-bulk-attendance-receipts.sql");
        migration("2026-11-22-teaching-bulk-attendance-undo.sql");
        String lesson = lesson(classA);
        String checkedIn = service.detail(2, "STUDENT", lesson).entries().get(0).studentId();
        String pending = service.detail(3, "STUDENT", lesson).entries().get(0).studentId();
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var checkIns = checkIns();
        var round = tx.execute(s -> checkIns.start(5, lesson,
                new ClassCheckInService.Start(ClassCheckInService.Method.PASSWORD, CHECK_IN_CENTER, null))).round();
        assertTrue(tx.execute(s -> checkIns.submit(2, lesson, "a".repeat(64),
                new ClassCheckInService.Submission(round.id(), null, CHECK_IN_CENTER, null, round.password()))).recorded());

        var preview = service.previewBulkAttendance(5, lesson, classA);
        assertEquals(1, preview.count());
        String requestId = UUID.randomUUID().toString();
        var input = new TeachingService.BulkAttendanceInput(preview.revision(), classA, preview.count(), requestId);
        var applied = tx.execute(s -> service.recordBulkAttendance(5, lesson, input));
        assertTrue(applied.reversible());
        fail(403, () -> tx.execute(s -> service.undoBulkAttendance(2, lesson, requestId)));
        var undone = tx.execute(s -> service.undoBulkAttendance(5, lesson, requestId));
        assertFalse(undone.reversible());
        assertEquals(applied.revision() + 1, undone.undoneRevision());
        assertEquals("ON_TIME", db.queryForObject("SELECT status FROM teaching_attendance WHERE lesson_id=? AND student_id=?",
                String.class, lesson, checkedIn));
        assertEquals("UNKNOWN", db.queryForObject("SELECT status FROM teaching_attendance WHERE lesson_id=? AND student_id=?",
                String.class, lesson, pending));
        assertEquals(1, checkIns.teacher(5, lesson).roundReceipt().signedCount());
        assertEquals(1, db.queryForObject("""
                SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND student_id=?
                    AND old_status='ON_TIME' AND new_status='UNKNOWN' AND reason='教师撤销本次批量到课'
                """, Integer.class, lesson, pending));
        clock.value = Instant.parse("2026-10-14T03:45:00Z");
        assertEquals(undone, service.bulkAttendanceReceipt(5, lesson, requestId));
        assertEquals(undone, service.bulkAttendanceReceipt(5, lesson, requestId, true));
        assertEquals(undone, tx.execute(s -> service.undoBulkAttendance(5, lesson, requestId)));
        assertEquals(undone, tx.execute(s -> service.recordBulkAttendance(5, lesson, input)));
        assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, lesson));
    }

    @Test void undoOfAnOlderBatchLeavesNewerAttendanceChangesIntact() throws Exception {
        migration("2026-11-20-teaching-bulk-attendance-receipts.sql");
        migration("2026-11-22-teaching-bulk-attendance-undo.sql");
        String lesson = lesson(classA);
        clock.value = Instant.parse("2026-10-14T02:05:00Z");
        var preview = service.previewBulkAttendance(5, lesson, null);
        String request = UUID.randomUUID().toString();
        var input = new TeachingService.BulkAttendanceInput(preview.revision(), null, preview.count(), request);
        var saved = tx.execute(s -> service.recordBulkAttendance(5, lesson, input));
        String student = service.detail(2, "STUDENT", lesson).entries().get(0).studentId();
        tx.execute(s -> service.mark(5, lesson, marks(saved.revision(), false, "合成迟到更正",
                new TeachingService.Mark(student, "LATE"))));
        fail(409, () -> tx.execute(s -> service.undoBulkAttendance(5, lesson, request)));
        assertEquals("LATE", service.detail(2, "STUDENT", lesson).entries().get(0).status());
        assertEquals(new TeachingService.BulkAttendance(saved.revision(), saved.classId(), saved.count(), false, null),
                service.bulkAttendanceReceipt(5, lesson, request));
        assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, lesson));
    }
    @Test void correctionsAreAuditedAndStaleTabsCannotOverwrite() {
        String id=lesson(classA); String student=service.detail(5,"TEACHER",id).entries().get(0).studentId(); clock.value=Instant.parse("2026-10-14T02:05:00Z");
        tx.execute(s->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(student,"ABSENT"))));
        fail(409,()->service.mark(5,id,marks(0,false,"更正",new TeachingService.Mark(student,"LATE"))));
        fail(400,()->service.mark(5,id,marks(1,false,"",new TeachingService.Mark(student,"LATE"))));
        tx.execute(s->service.mark(5,id,marks(1,false,"迟到补记",new TeachingService.Mark(student,"LATE"))));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?",Integer.class,id));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE old_status='ABSENT' AND new_status='LATE' AND reason='迟到补记'",Integer.class));
    }
    @Test void rejectsEarlyRollCallAbsentBeforeStartDuplicateAndForeignStudents() {
        String id=lesson(classA); String student=service.detail(5,"TEACHER",id).entries().get(0).studentId();
        fail(409,()->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(student,"ON_TIME"))));
        clock.value=Instant.parse("2026-10-14T01:55:00Z");
        fail(400,()->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(student,"ABSENT"))));
        fail(400,()->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(student,"LATE"),new TeachingService.Mark(student,"ON_TIME"))));
        fail(400,()->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(UUID.randomUUID().toString(),"ON_TIME"))));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    @Test void remindersAreOneHourTenMinutesIdempotentAndPrivate() {
        String id=lesson(classA);
        clock.value=Instant.parse("2026-10-14T00:59:59Z"); assertEquals(0,service.dispatchDueNotices());
        clock.value=Instant.parse("2026-10-14T01:00:00Z"); assertEquals(2,service.dispatchDueNotices()); assertEquals(0,service.dispatchDueNotices());
        assertEquals(1,service.notices(2).size()); assertEquals(0,service.notices(5).size()); assertEquals(0,service.notices(4).size());
        clock.value=Instant.parse("2026-10-14T01:49:59Z"); assertEquals(0,service.dispatchDueNotices());
        clock.value=Instant.parse("2026-10-14T01:50:00Z"); assertEquals(1,service.dispatchDueNotices()); assertEquals("TEACHER_ROSTER",service.notices(5).get(0).kind());
        var notice=service.notices(2).get(0); fail(404,()->service.readNotice(3,notice.id())); service.readNotice(2,notice.id()); assertNotNull(service.notices(2).get(0).readAt());
        assertEquals(id,notice.lessonId());
    }
    @Test void canceledLessonsWithdrawNoticesAndCannotBeMarkedWithoutErasingHistory() {
        String id=lesson(classA); service.dispatchDueNotices(); assertEquals(1,service.notices(2).size());
        service.cancel(1,id,0); assertTrue(service.detail(5,"TEACHER",id).lesson().cancelled()); assertEquals(0,service.notices(2).size());
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance WHERE lesson_id=?",Integer.class,id));
        clock.value=Instant.parse("2026-10-14T02:00:00Z"); fail(409,()->service.mark(5,id,marks(1,false,"")));
    }
    @Test void missedWindowsDoNotEmitOldNotificationsAndDisabledModuleDoesNotTouchMissingTables() {
        lesson(classA); clock.value=Instant.parse("2026-10-14T02:00:01Z"); assertEquals(0,service.dispatchDueNotices());
        var disabled=new TeachingService(new JdbcTemplate(),new ObjectMapper(),false,clock); assertFalse(disabled.access(1).enabled()); assertEquals(0,disabled.dispatchDueNotices());
        assertTrue(disabled.localAnswer(1,"我今天上什么课").contains("尚未启用"));
    }
    @Test void generatedSemesterLessonsKeepWeeksAndChinaTimezoneAndNoDuplicateImport() {
        String id=UUID.randomUUID().toString(); var in=new TeachingService.CourseInput(id,classA,5L,"隔周示例","示例学期",LocalDate.of(2026,10,12),3,"10:00","11:40",List.of(1,3,3),"示例教室");
        assertEquals(id,tx.execute(s->service.createCourse(1,in))); assertEquals(id,tx.execute(s->service.createCourse(1,in)));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_lessons",Integer.class));
        assertEquals(Instant.parse("2026-10-14T02:00:00Z"),service.lessons(5,"TEACHER",date,date).get(0).startsAt());
        assertEquals(0,service.lessons(5,"TEACHER",date.plusWeeks(1),date.plusWeeks(1)).size());
        fail(409,()->service.createCourse(1,new TeachingService.CourseInput(UUID.randomUUID().toString(),classA,5L,in.name(),in.semester(),in.firstMonday(),3,"10:00","11:40",List.of(1,3),in.room())));
    }
    @Test void dayAnswerOnlyContainsOwnClassAndRequiresActualBinding() {
        lesson(classA); course(classB,5,"别班课程示例",List.of(1));
        String answer=service.myDay(2,date).answer(); assertTrue(answer.contains("示例课程")); assertTrue(answer.contains("示例教室A101")); assertTrue(answer.contains("任课教师")); assertFalse(answer.contains("别班课程"));
        assertTrue(service.myDay(8,date).answer().contains("还没有绑定")); assertTrue(TeachingService.isMyDayQuestion("我今天上什么课，在哪上")); assertFalse(TeachingService.isMyDayQuestion("全校今天谁旷课"));
    }
    @Test void invalidDatesClockTimesAndOtherSchoolBindingsFailBeforeWriting() {
        int before=db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class);
        fail(400,()->service.createCourse(1,new TeachingService.CourseInput(UUID.randomUUID().toString(),classA,9L,"A","B",LocalDate.of(2026,10,12),3,"10:00","11:00",List.of(1),"教室")));
        fail(400,()->service.createCourse(1,new TeachingService.CourseInput(UUID.randomUUID().toString(),classA,5L,"A","B",LocalDate.of(2026,10,12),3,"第1节","第2节",List.of(1),"教室")));
        assertEquals(before,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));
    }
    @Test void explicitStudentBindingIsSchoolScopedRevisionCheckedAndAudited() {
        var member=service.members(1,classC).get(0); assertNull(member.userId());
        fail(400,()->service.bindMember(1,member.id(),new TeachingService.AccountBinding(9L,null)));
        tx.execute(s->{ service.bindMember(1,member.id(),new TeachingService.AccountBinding(8L,null)); return null; });
        assertEquals(8L,service.members(1,classC).get(0).userId());
        fail(409,()->service.bindMember(1,member.id(),new TeachingService.AccountBinding(6L,null)));
        fail(403,()->service.members(2,classC));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
    }
    @Test void changingAnAccountRetiresOnlyItsDeviceAuthorizationAndPendingRequest() {
        String lessonId = lesson(classA);
        var members = service.members(1, classA);
        String student = members.get(0).id(), classmate = members.get(1).id();
        String oldDigest = "a".repeat(64);
        db.execute("CREATE TABLE teaching_check_in_active_devices(school_id BIGINT,student_id VARCHAR(36),device_digest CHAR(64),verified_user_id BIGINT)");
        db.execute("CREATE TABLE teaching_check_in_device_reviews(student_id VARCHAR(36))");
        db.update("INSERT INTO teaching_check_in_active_devices VALUES(1,?,?,2),(1,?,?,3)",
                student, oldDigest, classmate, "b".repeat(64));
        db.update("INSERT INTO teaching_check_in_device_reviews VALUES(?),(?)", student, classmate);
        db.update("UPDATE teaching_attendance SET status='ON_TIME' WHERE lesson_id=? AND student_id=?", lessonId, student);

        fail(409, () -> service.bindMember(1, student, new TeachingService.AccountBinding(6L, 7L)));
        tx.executeWithoutResult(ignored -> service.bindMember(1, student, new TeachingService.AccountBinding(2L, 2L)));
        assertEquals(2L, db.queryForObject("SELECT verified_user_id FROM teaching_check_in_active_devices WHERE student_id=?",
                Long.class, student));
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM teaching_check_in_device_reviews", Integer.class));

        tx.executeWithoutResult(ignored -> service.bindMember(1, student, new TeachingService.AccountBinding(6L, 2L)));
        assertNull(db.queryForObject("SELECT verified_user_id FROM teaching_check_in_active_devices WHERE student_id=?",
                Long.class, student));
        assertEquals(oldDigest, db.queryForObject("SELECT device_digest FROM teaching_check_in_active_devices WHERE student_id=?",
                String.class, student));
        assertEquals(List.of(classmate), db.queryForList("SELECT student_id FROM teaching_check_in_device_reviews", String.class));
        assertEquals(3L, db.queryForObject("SELECT verified_user_id FROM teaching_check_in_active_devices WHERE student_id=?",
                Long.class, classmate));
        assertEquals("ON_TIME", db.queryForObject("SELECT status FROM teaching_attendance WHERE lesson_id=? AND student_id=?",
                String.class, lessonId, student));
    }
    @Test void recordedCorrectionsKeepCompletionAndNullStatusesRejectCleanly() {
        String id=lesson(classA); var e=service.detail(5,"TEACHER",id).entries(); clock.value=Instant.parse("2026-10-14T02:10:00Z");
        fail(400,()->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(e.get(0).studentId(),null))));
        tx.execute(s->service.mark(5,id,marks(0,true,"",new TeachingService.Mark(e.get(0).studentId(),"ON_TIME"),new TeachingService.Mark(e.get(1).studentId(),"ON_TIME"))));
        var changed=tx.execute(s->service.mark(5,id,marks(1,false,"实际迟到",new TeachingService.Mark(e.get(1).studentId(),"LATE"))));
        assertTrue(changed.lesson().finalized());
    }
    @Test void batchedListCountsMatchDetailAndStudentFilteringNeverBorrowsClassmateRows() {
        lesson(classA);course(classA,5,"同班第二门课程",List.of(1));course(classB,5,"别班课程",List.of(1));
        clock.value=Instant.parse("2026-10-14T02:10:00Z");
        var teacher=service.lessons(5,"TEACHER",date,date);assertEquals(3,teacher.size());
        for(var lesson:teacher){var entries=service.detail(5,"TEACHER",lesson.id()).entries();tx.execute(s->service.mark(5,lesson.id(),marks(0,false,"",new TeachingService.Mark(entries.get(0).studentId(),"ON_TIME"))));}
        for(var lesson:service.lessons(5,"TEACHER",date,date))assertEquals(service.detail(5,"TEACHER",lesson.id()).lesson().counts(),lesson.counts());
        var self=service.lessons(2,"STUDENT",date,date);assertEquals(2,self.size());
        for(var lesson:self){assertEquals(1,lesson.counts().total());assertEquals(1,lesson.counts().onTime());assertEquals(service.detail(2,"STUDENT",lesson.id()).lesson().counts(),lesson.counts());}
        for(var lesson:service.lessons(3,"STUDENT",date,date)){assertEquals(1,lesson.counts().unknown());assertEquals(0,lesson.counts().onTime());}
    }
    @Test void missingSchoolCannotBecomeImplicitZeroTenantEvenForAnAdmin() {
        db.update("UPDATE users SET school_id=NULL WHERE id=1");
        fail(403,()->service.createClass(1,new TeachingService.ClassInput(UUID.randomUUID().toString(),"合成学院","合成班",List.of(new TeachingService.Member("invalid-tenant","合成未绑定同学",null)))));
        db.update("UPDATE users SET school_id=0 WHERE id=5");fail(403,()->service.access(5));
    }
    @Test void additiveTeachingSchemaCanBeReappliedWithoutDuplicateIndexFailure() throws Exception {
        for(String sql:Files.readString(Path.of("../deploy/migrations/2026-10-14-teaching-attendance.sql")).split(";")) if(!sql.isBlank())db.execute(sql);
        assertEquals(3,service.classes(1).size());assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_students",Integer.class));
    }
    @Test void adminConfigurationPagesReachEveryClassWithoutUsingLegacyArrayAndPinSelectedOutsideSearch() {
        for(int i=0;i<501;i++) db.update("INSERT INTO teaching_classes(id,school_id,college,name,request_hash) VALUES(?,1,?,?,?)",UUID.randomUUID().toString(),"容量学院","容量班"+String.format("%03d",i),"synthetic-"+i);
        fail(400,()->service.classes(1));
        Set<String> ids=new HashSet<>();
        for(int i=0;i<21;i++) {var p=service.configurationPage(1,"CLASS",i,25,"",classA);assertEquals(504,p.total());assertEquals(classA,p.selected().value());for(var row:p.items())assertTrue(ids.add(row.value()));}
        assertEquals(504,ids.size());
        var none=service.configurationPage(1,"CLASS",0,25,"not-existing",classA);assertEquals(0,none.total());assertEquals(classA,none.selected().value());
        var colleges=service.configurationPage(1,"COLLEGE",0,1,"","示例学院乙");assertEquals(3,colleges.total());assertEquals("示例学院乙",colleges.selected().value());
        var foreign=UUID.randomUUID().toString();db.update("INSERT INTO teaching_classes(id,school_id,college,name,request_hash) VALUES(?,2,'私有学院','外校班','foreign')",foreign);
        assertNull(service.configurationPage(1,"CLASS",0,25,"",foreign).selected());
        fail(403,()->service.configurationPage(2,"CLASS",0,25,"",classA));
        fail(400,()->service.configurationPage(1,"CLASS",22,25,"",classA));
        fail(400,()->service.configurationPage(1,"CLASS",0,101,"",classA));
    }
    @Test void configurationSearchTreatsWildcardCharactersAsLiteralText() {
        var id=UUID.randomUUID().toString();db.update("INSERT INTO teaching_classes(id,school_id,college,name,request_hash) VALUES(?,1,'合成!学院','合成_班%','literal')",id);
        for(String search:List.of("_","%","!")) assertEquals(1,service.configurationPage(1,"CLASS",0,25,search,"").total());
        assertEquals(0,service.configurationPage(1,"COLLEGE",0,25,"%","").total());
    }
    @Test void returningCompletedRecordToUnknownReopensPendingAndPreservesAuditedHistory() {
        String id=lesson(classA);var e=service.detail(5,"TEACHER",id).entries();clock.value=Instant.parse("2026-10-14T02:10:00Z");
        tx.execute(s->service.mark(5,id,marks(0,true,"",new TeachingService.Mark(e.get(0).studentId(),"ON_TIME"),new TeachingService.Mark(e.get(1).studentId(),"ON_TIME"))));
        fail(400,()->service.mark(5,id,marks(1,false,"",new TeachingService.Mark(e.get(0).studentId(),"UNKNOWN"))));
        var reopened=tx.execute(s->service.mark(5,id,marks(1,false,"记录待重新核对",new TeachingService.Mark(e.get(0).studentId(),"UNKNOWN"))));
        assertFalse(reopened.lesson().finalized());assertEquals(1,reopened.lesson().counts().unknown());assertEquals(0,reopened.lesson().counts().absent());assertEquals(2,reopened.lesson().revision());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND old_status='ON_TIME' AND new_status='UNKNOWN' AND reason='记录待重新核对'",Integer.class,id));
        fail(400,()->service.mark(5,id,marks(2,true,"")));
        var restored=tx.execute(s->service.mark(5,id,marks(2,true,"",new TeachingService.Mark(e.get(0).studentId(),"ON_TIME"))));assertTrue(restored.lesson().finalized());
    }
    @Test void missingTeacherAccountDoesNotEraseAuthorizedCourseOrAttendanceHistory() {
        String id=lesson(classA);service.grant(1,new TeachingService.GrantInput(6L,"COUNSELOR",classA),false);service.grant(1,new TeachingService.GrantInput(7L,"SECRETARY","示例学院甲"),false);
        clock.value=Instant.parse("2026-10-14T02:10:00Z");var entry=service.detail(5,"TEACHER",id).entries().get(0);
        tx.execute(s->service.mark(5,id,marks(0,false,"",new TeachingService.Mark(entry.studentId(),"LATE"))));
        // Deletion is only in this disposable H2 fixture. Never apply to a real account.
        db.update("DELETE FROM users WHERE id=5");
        for(long user:new long[]{2,6,7}) {String role=user==2?"STUDENT":user==6?"COUNSELOR":"SECRETARY";var records=service.lessons(user,role,date,date);assertEquals(1,records.size());assertEquals("教师账号未绑定",records.get(0).teacher());assertEquals(1,records.get(0).counts().late());assertEquals(id,service.detail(user,role,id).lesson().id());}
        fail(403,()->service.detail(5,"TEACHER",id));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    @Test void repeatedReminderScanSkipsExistingRecipientsWithoutAnotherInsertAttempt() {
        lesson(classA);var tracedDb=org.mockito.Mockito.spy(db);var traced=new TeachingService(tracedDb,new ObjectMapper(),true,clock);
        assertEquals(2,traced.dispatchDueNotices());org.mockito.Mockito.clearInvocations(tracedDb);assertEquals(0,traced.dispatchDueNotices());
        org.mockito.Mockito.verify(tracedDb,org.mockito.Mockito.never()).update(org.mockito.ArgumentMatchers.startsWith("INSERT INTO teaching_notices"),org.mockito.ArgumentMatchers.any(Object[].class));
        clock.value=Instant.parse("2026-10-14T01:55:00Z");assertEquals(1,traced.dispatchDueNotices());org.mockito.Mockito.clearInvocations(tracedDb);assertEquals(0,traced.dispatchDueNotices());
        org.mockito.Mockito.verify(tracedDb,org.mockito.Mockito.never()).update(org.mockito.ArgumentMatchers.startsWith("INSERT INTO teaching_notices"),org.mockito.ArgumentMatchers.any(Object[].class));
        assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM teaching_notices",Integer.class));
    }
    @Test void inactiveTeacherDoesNotSuppressStudentRemindersOrReceiveRosterReminder() {
        lesson(classA);db.update("UPDATE users SET status=0 WHERE id=5");
        assertEquals(2,service.dispatchDueNotices());assertEquals(1,service.notices(2).size());
        clock.value=Instant.parse("2026-10-14T01:55:00Z");assertEquals(0,service.dispatchDueNotices());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_notices WHERE user_id=5",Integer.class));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_notices",Integer.class));
    }
    @Test void studentCanStillReadAndAcknowledgeReminderAfterTeacherAccountIsDeleted() {
        String id=lesson(classA);assertEquals(2,service.dispatchDueNotices());String notice=service.notices(2).get(0).id();
        // Only the disposable fixture loses its teacher account; the real database is untouched.
        db.update("DELETE FROM users WHERE id=5");
        var inbox=service.notices(2);assertEquals(1,inbox.size());assertEquals(id,inbox.get(0).lessonId());assertEquals("教师账号未绑定",inbox.get(0).teacher());
        service.readNotice(2,notice);assertNotNull(service.notices(2).get(0).readAt());
        clock.value=Instant.parse("2026-10-14T01:55:00Z");assertEquals(0,service.dispatchDueNotices());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_notices WHERE user_id=5",Integer.class));
        service.cancel(1,id,0);assertTrue(service.notices(2).isEmpty());fail(404,()->service.readNotice(2,notice));
    }
    @Test void teacherAccountMovedToAnotherSchoolCannotLeakCurrentNameOrReceiveReminder() {
        String id=lesson(classA);db.update("UPDATE users SET school_id=2,nickname='其他学校私有姓名' WHERE id=5");
        assertEquals("教师账号未绑定",service.detail(2,"STUDENT",id).lesson().teacher());
        assertEquals(2,service.dispatchDueNotices());assertEquals("教师账号未绑定",service.notices(2).get(0).teacher());
        clock.value=Instant.parse("2026-10-14T01:55:00Z");assertEquals(0,service.dispatchDueNotices());assertTrue(service.notices(5).isEmpty());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_notices WHERE user_id=5",Integer.class));
        fail(403,()->service.detail(5,"TEACHER",id));
    }
    @Test @Timeout(20) void largeDueWindowMakesBoundedProgressAndDoesNotStarveLaterStudentOrTeacherPass() {
        for(int i=0;i<501;i++)course(classA,5,"批次合成课程"+i,List.of(1));
        clock.value=Instant.parse("2026-10-14T01:00:00Z");
        assertEquals(200,dispatchInTransaction());
        assertEquals(100,db.queryForObject("SELECT COUNT(DISTINCT lesson_id) FROM teaching_notices",Integer.class));
        for(int i=0;i<4;i++)assertEquals(200,dispatchInTransaction());
        assertEquals(2,dispatchInTransaction());assertEquals(0,dispatchInTransaction());
        assertEquals(501,db.queryForObject("SELECT COUNT(DISTINCT lesson_id) FROM teaching_notices",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_notices WHERE kind='TEACHER_ROSTER'",Integer.class));
        clock.value=Instant.parse("2026-10-14T01:55:00Z");
        for(int i=0;i<5;i++)assertEquals(100,dispatchInTransaction());
        assertEquals(1,dispatchInTransaction());assertEquals(0,dispatchInTransaction());
        assertEquals(1503,db.queryForObject("SELECT COUNT(*) FROM teaching_notices",Integer.class));
        assertEquals(501,db.queryForObject("SELECT COUNT(*) FROM teaching_notices WHERE kind='TEACHER_ROSTER'",Integer.class));
    }
    @Test @Timeout(20) void unavailableRecipientLessonsDoNotConsumeThePendingReminderBatch() {
        for(int i=0;i<501;i++)course(classC,8,"无活跃收件人合成课程"+i,List.of(1));
        lesson(classA);db.update("UPDATE users SET status=0 WHERE id=8");clock.value=Instant.parse("2026-10-14T01:55:00Z");
        assertEquals(3,dispatchInTransaction());assertEquals(0,dispatchInTransaction());
        assertEquals(1,db.queryForObject("SELECT COUNT(DISTINCT lesson_id) FROM teaching_notices",Integer.class));
        assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM teaching_notices",Integer.class));
    }
}
