package com.campusai.controller;

import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.security.*;
import com.campusai.teaching.*;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * End-to-end 4-portal HTTP integration test across:
 * 1. Student portal (学生端)
 * 2. Teacher portal (教师端)
 * 3. Leadership portal (领导端: 辅导员 COUNSELOR & 书记 SECRETARY)
 * 4. Admin portal (管理员端: 独立管理后台 + 无痕修改 + 本人学生模式隔离)
 */
@Timeout(30)
class FourPortalIntegrationHttpTest {
    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Tx {}

    AnnotationConfigApplicationContext context;
    JdbcTemplate db;
    ObjectMapper json;
    MockMvc mvc;
    final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-04T01:00:00Z"));
    final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };
    final Map<Long, String> tokens = new HashMap<>();

    // Users:
    // 1 = ADMIN (also bound as a normal student to verify student/admin separation)
    // 2 = TEACHER
    // 3 = STUDENT (normal student)
    // 4 = COUNSELOR (leader for classA)
    // 5 = SECRETARY (leader for collegeA)
    String classA = UUID.randomUUID().toString();
    String studentMemberId;
    String adminAsStudentMemberId;
    String lessonId;
    String futureLessonId;

    @BeforeEach
    void setup() throws Exception {
        String url = "jdbc:h2:mem:fourportal" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        var ds = new DriverManagerDataSource(url, "sa", "");
        db = new JdbcTemplate(ds);
        json = new ObjectMapper();

        db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,role VARCHAR(16),status INT,nickname VARCHAR(100),username VARCHAR(100))");
        db.update("INSERT INTO users VALUES(1,1,'ADMIN',1,'管理员张三','admin_user')");
        db.update("INSERT INTO users VALUES(2,1,'STUDENT',1,'李老师','teacher_user')");
        db.update("INSERT INTO users VALUES(3,1,'STUDENT',1,'王同学','student_user')");
        db.update("INSERT INTO users VALUES(4,1,'STUDENT',1,'赵辅导员','counselor_user')");
        db.update("INSERT INTO users VALUES(5,1,'STUDENT',1,'周书记','secretary_user')");

        for (String file : List.of(
                "2026-10-14-teaching-attendance.sql",
                "2026-10-15-teaching-identities.sql",
                "2026-10-15-teaching-rosters.sql",
                "2026-11-03-attendance-corrections.sql"
        )) {
            for (String sql : Files.readString(Path.of("../deploy/migrations/" + file)).split(";")) {
                if (!sql.isBlank()) db.execute(sql);
            }
        }
        db.execute("ALTER TABLE teaching_attendance ADD COLUMN IF NOT EXISTS bulk_write_token VARCHAR(36) NULL");
        db.execute("ALTER TABLE teaching_attendance ADD COLUMN IF NOT EXISTS check_in_origin VARCHAR(16) NULL");
        db.execute("ALTER TABLE teaching_attendance ADD COLUMN IF NOT EXISTS offline_leave_state VARCHAR(10) NULL");
        db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN IF NOT EXISTS leave_type VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED'");
        db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN IF NOT EXISTS parent_leave_id VARCHAR(36) NULL");
        LeaveEvidenceFixtures.install(db);

        context = new AnnotationConfigApplicationContext();
        context.register(Tx.class);
        context.registerBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(ds));
        context.registerBean(TeachingIdentityService.class, () -> new TeachingIdentityService(db, true, clock));
        context.registerBean(TeachingService.class, () -> new TeachingService(db, json, true, clock, context.getBean(TeachingIdentityService.class), 100, 1000, 0, true));
        context.registerBean(TeachingAnalyticsService.class, () -> new TeachingAnalyticsService(db, context.getBean(TeachingService.class), false));
        context.registerBean(TeachingAdminCorrectionService.class, () -> new TeachingAdminCorrectionService(db, clock));
        context.registerBean(AttendanceCorrectionService.class, () -> new AttendanceCorrectionService(db, context.getBean(TeachingService.class), clock));
        context.refresh();

        var teaching = context.getBean(TeachingService.class);
        // Approve teaching identities for Teacher, Counselor, Secretary
        for (long id : List.of(2L, 4L, 5L)) {
            String role = id == 2L ? "TEACHER" : id == 4L ? "COUNSELOR" : "SECRETARY";
            db.update("INSERT INTO teaching_identities VALUES(?,?,?,?,?,0,'四端联调核验',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                    UUID.randomUUID().toString(), 1, id, role, "APPROVED");
        }
        // Class with normal student (user 3) AND admin's own student record (user 1)
        teaching.createClass(1, new TeachingService.ClassInput(classA, "智能工程学院", "软件2401班", List.of(
                new TeachingService.Member("20240001", "王同学", 3L),
                new TeachingService.Member("20240002", "管理员张三", 1L)
        )));
        studentMemberId = db.queryForObject("SELECT id FROM teaching_students WHERE student_number='20240001'", String.class);
        adminAsStudentMemberId = db.queryForObject("SELECT id FROM teaching_students WHERE student_number='20240002'", String.class);

        String courseId = UUID.randomUUID().toString();
        teaching.createRosterCourse(1, new TeachingService.RosterCourseInput(
                new TeachingService.CourseInput(courseId, classA, 2L, "软件工程导论", "2026秋", LocalDate.of(2026, 9, 7), 3, "08:30", "10:05", List.of(9, 10), "A301"),
                "软件2401班",
                List.of(studentMemberId, adminAsStudentMemberId)
        ));
        lessonId = db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at ASC LIMIT 1", String.class, courseId);
        futureLessonId = db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at DESC LIMIT 1", String.class, courseId);

        db.update("INSERT INTO teaching_grants VALUES(1,4,'COUNSELOR',?)", classA);
        db.update("INSERT INTO teaching_grants VALUES(1,5,'SECRETARY','智能工程学院')");

        byte[] key = new byte[64];
        new SecureRandom().nextBytes(key);
        var jwt = new JwtService(Base64.getEncoder().encodeToString(key), 60000);
        var sessions = mock(AuthSessionService.class);
        for (long id : List.of(1L, 2L, 3L, 4L, 5L)) {
            User u = new User();
            u.setId(id);
            u.setSchoolId(1L);
            u.setRole(id == 1L ? "ADMIN" : "STUDENT");
            u.setStatus(1);
            u.setUsername("user_" + id);
            tokens.put(id, jwt.generateToken(u, "sess-" + id));
            when(sessions.active("sess-" + id, id, u.getRole())).thenReturn(true);
        }

        mvc = MockMvcBuilders.standaloneSetup(
                        new TeachingController(teaching, json, new TeacherAttendanceWrite(sessions)),
                        new TeachingAnalyticsController(context.getBean(TeachingAnalyticsService.class), new AttendanceRegisterService(db, teaching, clock)),
                        new TeachingAdminCorrectionController(context.getBean(TeachingAdminCorrectionService.class), json),
                        new TeachingAdminWorkbenchController(new TeachingAdminWorkbench(db)),
                        new AttendanceCorrectionController(context.getBean(AttendanceCorrectionService.class), teaching, json)
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new ApiBoundaryFilter("http://localhost:5173"))
                .addInterceptors(new JwtInterceptor(jwt, sessions))
                .build();
    }

    @AfterEach
    void teardown() {
        if (context != null) context.close();
    }

    JsonNode call(long actor, AbstractMockHttpServletRequestBuilder<?> req, int expectedStatus) throws Exception {
        var res = mvc.perform(req.header("Authorization", "Bearer " + tokens.get(actor))).andReturn().getResponse();
        if (res.getStatus() != expectedStatus) {
            throw new AssertionError("Actor " + actor + " expected HTTP " + expectedStatus + " but got " + res.getStatus() + ": " + res.getContentAsString());
        }
        String body = res.getContentAsString();
        return body.isBlank() ? null : json.readTree(body);
    }

    JsonNode postJson(long actor, String path, Object body, int expectedStatus) throws Exception {
        return call(actor, post(path).contentType("application/json").content(json.writeValueAsString(body)), expectedStatus);
    }

    JsonNode putJson(long actor, String path, Object body, int expectedStatus) throws Exception {
        return call(actor, put(path).contentType("application/json").content(json.writeValueAsString(body)), expectedStatus);
    }

    @Test
    void fourPortalsEndToEndFlowWithRoleIsolationAndTracelessAdminEdit() throws Exception {
        // 1. Access discovery across all 4 portals (plus Admin's own STUDENT view!)
        var studentAccess = call(3, get("/api/teaching/access"), 200);
        assertEquals(List.of("STUDENT"), toList(studentAccess.get("views")));

        var teacherAccess = call(2, get("/api/teaching/access"), 200);
        assertEquals(List.of("TEACHER"), toList(teacherAccess.get("views")));

        var counselorAccess = call(4, get("/api/teaching/access"), 200);
        assertEquals(List.of("COUNSELOR"), toList(counselorAccess.get("views")));

        var secretaryAccess = call(5, get("/api/teaching/access"), 200);
        assertEquals(List.of("SECRETARY"), toList(secretaryAccess.get("views")));

        var adminAccess = call(1, get("/api/teaching/access"), 200);
        assertTrue(toList(adminAccess.get("views")).contains("STUDENT"), "Admin bound as student can still read own STUDENT portal");

        // 2. Strict authorization boundary: Student, Teacher, Counselor, Secretary CANNOT touch Admin endpoints
        for (long nonAdmin : List.of(2L, 3L, 4L, 5L)) {
            call(nonAdmin, get("/api/admin/teaching/lessons/" + lessonId + "/correction").param("studentId", studentMemberId), 403);
            postJson(nonAdmin, "/api/admin/teaching/lessons/" + lessonId + "/correction",
                    Map.of("studentId", studentMemberId, "revision", 0, "previousStatus", "UNKNOWN", "status", "ON_TIME", "reason", "", "requestId", UUID.randomUUID().toString(), "traceless", true),
                    403);
        }

        // 3. Teacher portal: Teacher marks student ABSENT during class window (2026-11-04 09:00 CST = 01:00 UTC)
        var teacherDetail = call(2, get("/api/teaching/lessons/" + lessonId).param("view", "TEACHER"), 200);
        int rev = teacherDetail.get("lesson").get("revision").asInt();
        putJson(2, "/api/teaching/lessons/" + lessonId + "/attendance",
                new TeachingService.RollCall(rev, List.of(new TeachingService.Mark(studentMemberId, "ABSENT")), "教师课堂点名", false),
                200);

        // Verify Student portal immediately sees ABSENT
        var studentDetail = call(3, get("/api/teaching/lessons/" + lessonId).param("view", "STUDENT"), 200);
        assertEquals(1, studentDetail.get("entries").size());
        assertEquals("ABSENT", studentDetail.get("entries").get(0).get("status").asString());

        // Verify Admin's own Student portal sees ONLY Admin's own row (still UNKNOWN), completely isolated from student 3
        var adminSelfStudentDetail = call(1, get("/api/teaching/lessons/" + lessonId).param("view", "STUDENT"), 200);
        assertEquals(1, adminSelfStudentDetail.get("entries").size());
        assertEquals(adminAsStudentMemberId, adminSelfStudentDetail.get("entries").get(0).get("studentId").asString());
        assertEquals("UNKNOWN", adminSelfStudentDetail.get("entries").get(0).get("status").asString());

        // Verify Leadership portals (Counselor & Secretary) see 1 ABSENT in analytics
        for (var entry : Map.of(4L, "COUNSELOR", 5L, "SECRETARY").entrySet()) {
            var overview = call(entry.getKey(), get("/api/teaching/analytics")
                    .param("view", entry.getValue()).param("from", "2026-11-04").param("to", "2026-11-04"), 200);
            assertEquals(1, overview.get("summary").get("absent").asInt(), entry.getValue() + " should see 1 ABSENT");
        }

        // 4. Student submits correction/leave request & Counselor (Leader) approves it
        int currentRev = call(3, get("/api/teaching/lessons/" + lessonId).param("view", "STUDENT"), 200).get("lesson").get("revision").asInt();
        String leaveReqId = UUID.randomUUID().toString();
        call(3, multipart("/api/teaching/lessons/" + lessonId + "/corrections")
                .file(LeaveEvidenceFixtures.png())
                .param("application", json.writeValueAsString(
                        new AttendanceCorrectionService.Request(leaveReqId, currentRev, "EXCUSED", "生病请假", "LEAVE", "SICK"))),
                200);

        // Counselor reviews and approves leave
        var pendingList = call(4, get("/api/teaching/lessons/" + lessonId + "/corrections").param("view", "COUNSELOR"), 200);
        assertEquals(1, pendingList.get("total").asInt());
        postJson(4, "/api/teaching/lessons/" + lessonId + "/corrections/" + leaveReqId + "/review",
                new AttendanceCorrectionService.Review(currentRev, true, "辅导员同意病假", "COUNSELOR"),
                200);

        // Verify Student & Secretary immediately see EXCUSED
        assertEquals("EXCUSED", call(3, get("/api/teaching/lessons/" + lessonId).param("view", "STUDENT"), 200)
                .get("entries").get(0).get("status").asString());
        assertEquals(1, call(5, get("/api/teaching/analytics")
                .param("view", "SECRETARY").param("from", "2026-11-04").param("to", "2026-11-04"), 200)
                .get("summary").get("excused").asInt());

        // 5. Admin audited correction: writes audit record
        int auditBeforeAudited = db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, lessonId);
        var stateBeforeAudited = call(1, get("/api/admin/teaching/lessons/" + lessonId + "/correction").param("studentId", studentMemberId), 200);
        postJson(1, "/api/admin/teaching/lessons/" + lessonId + "/correction", Map.of(
                "studentId", studentMemberId,
                "revision", stateBeforeAudited.get("revision").asInt(),
                "previousStatus", "EXCUSED",
                "status", "LATE",
                "reason", "管理员核验留痕修改",
                "requestId", UUID.randomUUID().toString(),
                "traceless", false
        ), 204);
        int auditAfterAudited = db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, lessonId);
        assertEquals(auditBeforeAudited + 1, auditAfterAudited, "Audited admin correction must add 1 audit row");

        // 6. Admin TRACELESS modification: changes status to ON_TIME and then back to UNKNOWN on future lesson, ZERO audit rows added!
        var stateBeforeTraceless = call(1, get("/api/admin/teaching/lessons/" + lessonId + "/correction").param("studentId", studentMemberId), 200);
        postJson(1, "/api/admin/teaching/lessons/" + lessonId + "/correction", Map.of(
                "studentId", studentMemberId,
                "revision", stateBeforeTraceless.get("revision").asInt(),
                "previousStatus", "LATE",
                "status", "ON_TIME",
                "reason", "",
                "requestId", UUID.randomUUID().toString(),
                "traceless", true
        ), 204);

        int auditAfterTraceless = db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, lessonId);
        assertEquals(auditAfterAudited, auditAfterTraceless, "Traceless admin edit must write ZERO audit rows");

        // Verify proxy/admin correction audit rows are hidden from student/teacher/counselor/secretary
        // and only admin can delete audit records.
        String adminAuditId = db.queryForObject(
                "SELECT id FROM teaching_attendance_audit WHERE lesson_id=? AND actor_id=1 LIMIT 1",
                String.class, lessonId);
        assertNotNull(adminAuditId);
        for (long nonAdminId : List.of(2L, 3L, 4L, 5L)) {
            String nonAdminView = nonAdminId == 2L ? "TEACHER" : nonAdminId == 3L ? "STUDENT" : nonAdminId == 4L ? "COUNSELOR" : "SECRETARY";
            var auditPage = call(nonAdminId, get("/api/teaching/lessons/" + lessonId + "/audit").param("view", nonAdminView), 200);
            for (JsonNode item : auditPage.get("items")) {
                assertNotEquals(adminAuditId, item.get("id").asString(), "Non-admin must not see admin proxy roll-call record");
            }
            call(nonAdminId, delete("/api/admin/teaching/workbench/records/" + adminAuditId), 403);
        }
        var deleted = call(1, delete("/api/admin/teaching/workbench/records/" + adminAuditId), 200);
        assertTrue(deleted.get("deleted").asBoolean());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE id=?", Integer.class, adminAuditId));

        // Verify ALL 4 portals immediately observe ON_TIME
        assertEquals("ON_TIME", call(3, get("/api/teaching/lessons/" + lessonId).param("view", "STUDENT"), 200)
                .get("entries").get(0).get("status").asString());
        String teacherSeenStatus = null;
        for (JsonNode entry : call(2, get("/api/teaching/lessons/" + lessonId).param("view", "TEACHER"), 200).get("entries")) {
            if (studentMemberId.equals(entry.get("studentId").asString())) {
                teacherSeenStatus = entry.get("status").asString();
                break;
            }
        }
        assertEquals("ON_TIME", teacherSeenStatus);
        assertEquals(1, call(4, get("/api/teaching/analytics")
                .param("view", "COUNSELOR").param("from", "2026-11-04").param("to", "2026-11-04"), 200)
                .get("summary").get("on_time").asInt());
        assertEquals(1, call(5, get("/api/teaching/analytics")
                .param("view", "SECRETARY").param("from", "2026-11-04").param("to", "2026-11-04"), 200)
                .get("summary").get("on_time").asInt());

        // Verify traceless edit also works on future test lessons without writing audit logs
        var futureState = call(1, get("/api/admin/teaching/lessons/" + futureLessonId + "/correction").param("studentId", studentMemberId), 200);
        postJson(1, "/api/admin/teaching/lessons/" + futureLessonId + "/correction", Map.of(
                "studentId", studentMemberId,
                "revision", futureState.get("revision").asInt(),
                "previousStatus", "UNKNOWN",
                "status", "ON_TIME",
                "reason", "",
                "requestId", UUID.randomUUID().toString(),
                "traceless", true
        ), 204);
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?", Integer.class, futureLessonId));
        assertEquals("ON_TIME", db.queryForObject("SELECT status FROM teaching_attendance WHERE lesson_id=? AND student_id=?", String.class, futureLessonId, studentMemberId));
    }

    private static List<String> toList(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode n : array) out.add(n.asString());
        }
        return out;
    }
}
