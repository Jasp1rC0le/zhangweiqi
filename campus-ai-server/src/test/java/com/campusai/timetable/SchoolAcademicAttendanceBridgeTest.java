package com.campusai.timetable;

import com.campusai.teaching.TeachingService;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchoolAcademicAttendanceBridgeTest {
    final JdbcTemplate db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:academic_link_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
    final CourseScheduleService schedules = mock(CourseScheduleService.class);
    final TeachingService teaching = mock(TeachingService.class);
    final SchoolAcademicSyncService.Profile profile = new SchoolAcademicSyncService.Profile("合成同学", "S001", "合成学院", "合成班");
    final LocalDate first = LocalDate.of(2026, 12, 21), last = LocalDate.of(2027, 1, 10);
    final CourseScheduleService.Input input = new CourseScheduleService.Input(0, "合成学期", first, 7,
            List.of(new CourseScheduleService.Course("合成晚课", 1, "18:20", "21:25", List.of(1, 2, 3), "F1-110", null, null, "合成教师")));
    SchoolAcademicAttendanceBridge fixture(boolean bound) {
        db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,status INT)");
        db.execute("INSERT INTO users VALUES(101,1,1),(202,2,1)");
        db.execute("ALTER TABLE users ADD COLUMN role VARCHAR(16) DEFAULT 'STUDENT'");
        db.execute("CREATE TABLE teaching_classes(id VARCHAR(36),school_id BIGINT,college VARCHAR(100),name VARCHAR(100))");
        db.execute("CREATE TABLE teaching_students(id VARCHAR(36),school_id BIGINT,class_id VARCHAR(36),student_number VARCHAR(40),name VARCHAR(100),user_id BIGINT)");
        db.update("INSERT INTO teaching_classes VALUES('class',1,?,?)", profile.college(), profile.className());
        // A same-number row in another school must never be used as evidence or a matching target.
        db.execute("INSERT INTO teaching_classes VALUES('other',2,'其他学院','其他班')");
        db.execute("INSERT INTO teaching_students VALUES('other',2,'other','S001','合成同学',202)");
        if (bound) db.update("INSERT INTO teaching_students VALUES('own',1,'class',?,?,101)", profile.studentNumber(), profile.name());
        when(teaching.scheduleExportPage(eq(101L), eq("STUDENT"), any(), any(), isNull(), anyInt()))
                .thenReturn(new TeachingService.ScheduleLessonPage(List.of(), 0));
        return new SchoolAcademicAttendanceBridge(db, schedules, teaching, true);
    }
    TeachingService.ScheduleLesson lesson(String id, LocalDate date, String room, String teacher, boolean cancelled) {
        return new TeachingService.ScheduleLesson(id, "合成晚课", "合成班", teacher, room,
                date.atTime(18, 20).atZone(TeachingService.ZONE).toInstant(),
                date.atTime(21, 25).atZone(TeachingService.ZONE).toInstant(), 1, cancelled, "class", 303);
    }
    @Test void unlinkedIdentityDoesNotSearchClaimOrDiscloseTheMatchingRoster() {
        var bridge = fixture(false);
        db.execute("INSERT INTO teaching_students VALUES('unclaimed',1,'class','S001','合成同学',NULL)");
        var link = bridge.reconcile(101, input, profile, 1, first, last, () -> true);
        assertEquals("UNLINKED", link.state()); assertNull(link.comparison()); verifyNoInteractions(teaching);
        assertNull(db.queryForObject("SELECT user_id FROM teaching_students WHERE id='unclaimed'", Long.class));
    }
    @Test void wrongStudentOrNameCannotOverwriteTheSchedule() {
        var bridge = fixture(true);
        for (var other : List.of(new SchoolAcademicSyncService.Profile("合成同学", "S002", profile.college(), profile.className()),
                new SchoolAcademicSyncService.Profile("不同同学", "S001", profile.college(), profile.className())))
            assertEquals(409, assertThrows(ResponseStatusException.class, () -> bridge.commit(101, input, other, 1, () -> true)).getStatusCode().value());
        verifyNoInteractions(schedules, teaching);
        assertEquals(101L, db.queryForObject("SELECT user_id FROM teaching_students WHERE id='own'", Long.class));
    }
    @Test void aMicroProgramClassDoesNotHideTheMatchingPrimaryRosterProfile() {
        var bridge = fixture(true);
        db.execute("CREATE TABLE teaching_intake_memberships(school_id BIGINT,student_id VARCHAR(36),class_id VARCHAR(36),status VARCHAR(20))");
        db.execute("INSERT INTO teaching_intake_memberships VALUES(1,'own','class','active')");
        var micro = new SchoolAcademicSyncService.Profile(profile.name(),profile.studentNumber(),"微专业学院","微专业班");
        assertEquals(profile,bridge.resolveProgramProfile(1,List.of(micro,profile)));
        verifyNoInteractions(schedules,teaching);
    }
    @Test void twoDistinctMatchingOfficialStudentNumbersNeverSelectAnArbitraryIdentity() {
        var bridge = fixture(true);
        db.execute("CREATE TABLE teaching_intake_memberships(school_id BIGINT,student_id VARCHAR(36),class_id VARCHAR(36),status VARCHAR(20))");
        db.execute("INSERT INTO teaching_students VALUES('second',1,'class','S002','合成同学',NULL)");
        db.execute("INSERT INTO teaching_intake_memberships VALUES(1,'own','class','active'),(1,'second','class','active')");
        var second = new SchoolAcademicSyncService.Profile(profile.name(),"S002",profile.college(),profile.className());
        assertEquals(409,assertThrows(ResponseStatusException.class,
                ()->bridge.resolveProgramProfile(1,List.of(profile,second))).getStatusCode().value());
        assertNull(db.queryForObject("SELECT user_id FROM teaching_students WHERE id='second'",Long.class));
        verifyNoInteractions(schedules,teaching);
    }
    @Test void incompleteSchoolIdentityCannotOverwriteAnAlreadyLinkedSchedule() {
        var bridge = fixture(true);
        assertEquals(422, assertThrows(ResponseStatusException.class, () -> bridge.commit(101, input,
                new SchoolAcademicSyncService.Profile("", "", "", ""), 1, () -> true)).getStatusCode().value());
        verifyNoInteractions(schedules);
    }
    @Test void changedClassKeepsThePersonalImportButDoesNotAlterAnyTeachingScope() {
        var bridge = fixture(true); var moved = new SchoolAcademicSyncService.Profile(profile.name(), profile.studentNumber(), profile.college(), "新班级");
        bridge.commit(101, input, moved, 1, () -> true);
        verify(schedules).saveAcademicImported(eq(101L), eq(input), eq(1L), any());
        assertEquals("CLASS_REVIEW", bridge.reconcile(101, input, moved, 1, first, last, () -> true).state());
        verifyNoInteractions(teaching);
        assertEquals("class", db.queryForObject("SELECT class_id FROM teaching_students WHERE id='own'", String.class));
    }
    @Test void currentSchoolAndSessionAreCheckedBeforeCommitAndReads() {
        var bridge = fixture(true);
        assertEquals(403, assertThrows(ResponseStatusException.class, () -> bridge.commit(101, input, profile, 2, () -> true)).getStatusCode().value());
        assertEquals(401, assertThrows(ResponseStatusException.class, () -> bridge.commit(101, input, profile, 1, () -> false)).getStatusCode().value());
        verifyNoInteractions(schedules, teaching);
    }
    @Test void allOccurrencesIncludingCrossYearAndSpecialEveningAreCompared() {
        var bridge = fixture(true);
        var rows = List.of(lesson("a", first, "F1-110（本校区）", "合成教师", false), lesson("b", first.plusWeeks(1), "F1-110", "合成教师", false), lesson("c", first.plusWeeks(2), "F1-110", "合成教师", false));
        when(teaching.scheduleExportPage(eq(101L), eq("STUDENT"), any(), any(), isNull(), eq(0))).thenReturn(new TeachingService.ScheduleLessonPage(rows, 3));
        var c = bridge.reconcile(101, input, profile, 1, first, last, () -> true).comparison();
        assertEquals(new SchoolAcademicAttendanceBridge.Comparison(3, 3, 3, 0, 0), c);
    }
    @Test void changesCancellationsAndDuplicateFormalLessonsAreNotSilentlyMerged() {
        var bridge = fixture(true);
        var rows = List.of(lesson("a", first, "F1-110", "合成教师", false), lesson("duplicate", first, "F1-110", "合成教师", false),
                lesson("changed-room", first.plusWeeks(1), "F1-111", "合成教师", false), lesson("cancelled", first.plusWeeks(2), "F1-110", "合成教师", true));
        when(teaching.scheduleExportPage(eq(101L), eq("STUDENT"), any(), any(), isNull(), eq(0))).thenReturn(new TeachingService.ScheduleLessonPage(rows, 4));
        assertEquals(new SchoolAcademicAttendanceBridge.Comparison(3, 3, 0, 3, 3), bridge.reconcile(101, input, profile, 1, first, last, () -> true).comparison());
    }
    @Test void explicitlyDifferentTeacherIsAReviewItem() {
        var bridge = fixture(true);
        when(teaching.scheduleExportPage(eq(101L), eq("STUDENT"), any(), any(), isNull(), eq(0)))
                .thenReturn(new TeachingService.ScheduleLessonPage(List.of(lesson("a", first, "F1-110", "另一个教师", false)), 1));
        assertEquals(0, bridge.reconcile(101, input, profile, 1, first, last, () -> true).comparison().matched());
    }
    @Test void normalizedDuplicatesRemainVisibleWithoutBreakingTheImportCount() {
        var bridge = fixture(true);
        var aliasedRoom = new CourseScheduleService.Course("合成晚课", 1, "18:20", "21:25",
                List.of(1), "F1-110（本校区）", null, null, "合成教师");
        var combined = new CourseScheduleService.Input(0, "合成学期", first, 7,
                List.of(input.courses().get(0), aliasedRoom));
        var rows = List.of(lesson("first", first, "F1-110", "合成教师", false),
                lesson("second", first.plusWeeks(1), "F1-110", "合成教师", false),
                lesson("third", first.plusWeeks(2), "F1-110", "合成教师", false));
        when(teaching.scheduleExportPage(eq(101L), eq("STUDENT"), any(), any(), isNull(), eq(0)))
                .thenReturn(new TeachingService.ScheduleLessonPage(rows, 3));
        assertEquals(new SchoolAcademicAttendanceBridge.Comparison(4, 3, 2, 2, 1),
                bridge.reconcile(101, combined, profile, 1, first, last, () -> true).comparison());
    }
    @Test void paginationReadsAllPagesAndMonthsWithinTheExistingPrivateStudentScope() {
        var bridge = fixture(true); var hundred = new ArrayList<TeachingService.ScheduleLesson>();
        for (int n = 0; n < 100; n++) hundred.add(lesson("extra" + n, first, "other", "合成教师", false));
        when(teaching.scheduleExportPage(101, "STUDENT", first, first.plusDays(30), null, 0)).thenReturn(new TeachingService.ScheduleLessonPage(hundred, 101));
        when(teaching.scheduleExportPage(101, "STUDENT", first, first.plusDays(30), null, 1)).thenReturn(new TeachingService.ScheduleLessonPage(List.of(lesson("a", first, "F1-110", "合成教师", false)), 101));
        var c = bridge.reconcile(101, input, profile, 1, first, first.plusDays(32), () -> true).comparison();
        assertEquals(101, c.attendance()); assertEquals(1, c.matched());
        verify(teaching).scheduleExportPage(101, "STUDENT", first.plusDays(31), first.plusDays(32), null, 0);
    }
    @Test void revokedSessionStopsTheNextPage() {
        var bridge = fixture(true); var active = new AtomicBoolean(true);
        when(teaching.scheduleExportPage(eq(101L), eq("STUDENT"), any(), any(), isNull(), eq(0))).thenAnswer(call -> {
            var rows = new ArrayList<TeachingService.ScheduleLesson>();
            for (int n = 0; n < 100; n++) rows.add(lesson("a" + n, first, "F1-110", "合成教师", false));
            active.set(false); return new TeachingService.ScheduleLessonPage(rows, 101);
        });
        assertEquals(401, assertThrows(ResponseStatusException.class, () -> bridge.reconcile(101, input, profile, 1, first, last, active::get)).getStatusCode().value());
        verify(teaching, never()).scheduleExportPage(anyLong(), anyString(), any(), any(), any(), eq(1));
    }
    @Test void incompleteAndOversizedFormalResultsCannotBecomeAValidComparison() {
        var bridge = fixture(true);
        for (var result : List.of(new TeachingService.ScheduleLessonPage(List.of(), 1), new TeachingService.ScheduleLessonPage(List.of(), 5001))) {
            when(teaching.scheduleExportPage(eq(101L), eq("STUDENT"), any(), any(), isNull(), eq(0))).thenReturn(result);
            assertThrows(ResponseStatusException.class, () -> bridge.reconcile(101, input, profile, 1, first, last, () -> true));
        }
    }
    @Test void disabledTeachingDoesNotQueryOrCreateAStudentBinding() {
        fixture(false); var bridge = new SchoolAcademicAttendanceBridge(db, schedules, teaching, false);
        assertEquals("DISABLED", bridge.reconcile(101, input, profile, 1, first, last, () -> true).state()); verifyNoInteractions(teaching);
    }
}
