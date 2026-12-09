package com.campusai.controller;

import com.campusai.teaching.TeacherAttendanceWrite;
import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.security.*;
import com.campusai.teaching.TeachingService;
import com.campusai.teaching.AttendanceCorrectionService;
import com.campusai.timetable.*;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Temporary H2 + real controllers/services/transaction proxies and signed test identities.
 * Session persistence is mocked; no configured secret, real account or MySQL is used. */
@Timeout(15)
class AttendanceClosureHttpTest {
    @Configuration @EnableTransactionManagement(proxyTargetClass=true) static class TxConfiguration {}
    static class MutableClock extends Clock {
        Instant value=Instant.parse("2026-10-14T04:59:59Z");
        public Instant instant(){return value;} public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return Clock.fixed(value,zone);}
    }
    AnnotationConfigApplicationContext context; JdbcTemplate db; TeachingService teaching;
    CourseScheduleService personal; MockMvc mvc; ObjectMapper json; MutableClock clock;
    AuthSessionService sessions; final Map<Long,String> tokens=new HashMap<>();
    final String classA=UUID.randomUUID().toString(),classB=UUID.randomUUID().toString(),classC=UUID.randomUUID().toString();
    String lessonA,syntheticSchema;
    DriverManagerDataSource source;
    @BeforeEach void setup() throws Exception {
        String url="jdbc:h2:mem:workflow"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1",username="sa",password="";
        if("true".equals(System.getenv("ATTENDANCE_MYSQL"))){
            String port=System.getenv("ZHONGDE_MYSQL_PORT");if(port==null||!port.matches("[0-9]{4,5}"))throw new IllegalStateException("Synthetic loopback MySQL only");
            username=System.getenv("ZHONGDE_MYSQL_USER");password=System.getenv("ZHONGDE_MYSQL_PASSWORD");
            syntheticSchema="attendance_synthetic_"+UUID.randomUUID().toString().replace("-","");
            String base="jdbc:mysql://127.0.0.1:"+port+"/";
            try(var c=java.sql.DriverManager.getConnection(base,username,password);var statement=c.createStatement()){statement.execute("CREATE DATABASE `"+syntheticSchema+"` CHARACTER SET utf8mb4");}
            url=base+syntheticSchema+"?serverTimezone=Asia/Shanghai";
        }
        var ds=new DriverManagerDataSource(url,username,password);source=ds;
        db=new JdbcTemplate(ds); json=new ObjectMapper(); clock=new MutableClock();
        db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,role VARCHAR(16),status INT,nickname VARCHAR(100),username VARCHAR(100))");
        for(int i=1;i<=9;i++) db.update("INSERT INTO users VALUES(?,?,?,?,?,?)",i,i==9?2:1,i==1?"ADMIN":"STUDENT",1,"合成用户"+i,"workflow"+i);
        db.execute("CREATE TABLE student_course_schedule_versions(user_id BIGINT PRIMARY KEY,revision INT NOT NULL)");
        db.execute("CREATE TABLE student_timetables(user_id BIGINT PRIMARY KEY)");
        db.execute("CREATE TABLE student_course_schedules(user_id BIGINT PRIMARY KEY,revision INT,semester VARCHAR(100),first_monday DATE,remind_days INT,courses_json LONGTEXT,imported_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,checked_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        for(String sql:Files.readString(Path.of("../deploy/migrations/2026-10-14-teaching-attendance.sql")).split(";")) if(!sql.isBlank()) db.execute(sql);
        for(String migration:List.of("2026-10-15-teaching-rosters.sql","2026-11-03-attendance-corrections.sql"))for(String sql:Files.readString(Path.of("../deploy/migrations/"+migration)).split(";"))if(!sql.isBlank())db.execute(sql);
        db.execute("ALTER TABLE teaching_attendance ADD COLUMN offline_leave_state VARCHAR(10) NULL");
        LeaveEvidenceFixtures.install(db);
        context=new AnnotationConfigApplicationContext(); context.register(TxConfiguration.class);
        context.registerBean(PlatformTransactionManager.class,()->new DataSourceTransactionManager(ds));
        context.registerBean(TeachingService.class,()->new TeachingService(db,json,true,clock,null,100,1000,0,true));
        context.registerBean(AttendanceCorrectionService.class,()->new AttendanceCorrectionService(db,context.getBean(TeachingService.class),clock));
        context.registerBean(CourseScheduleService.class,()->new CourseScheduleService(db,json));
        context.registerBean(UnifiedTimetableService.class,()->new UnifiedTimetableService(db,context.getBean(CourseScheduleService.class),context.getBean(TeachingService.class),1,clock));
        context.refresh(); teaching=context.getBean(TeachingService.class); personal=context.getBean(CourseScheduleService.class);
        assertTrue(AopUtils.isAopProxy(teaching)); assertTrue(AopUtils.isAopProxy(personal));
        byte[] key=new byte[64]; new SecureRandom().nextBytes(key);
        var jwt=new JwtService(Base64.getEncoder().encodeToString(key),60000); sessions=mock(AuthSessionService.class);
        for(long i=1;i<=9;i++) {
            User u=new User();u.setId(i);u.setRole(i==1?"ADMIN":"STUDENT");u.setUsername("workflow"+i);
            tokens.put(i,jwt.generateToken(u,"synthetic-"+i));when(sessions.active("synthetic-"+i,i,u.getRole())).thenReturn(true);
        }
        var unified=context.getBean(UnifiedTimetableService.class);assertTrue(AopUtils.isAopProxy(unified));
        mvc=MockMvcBuilders.standaloneSetup(new AttendanceCorrectionController(context.getBean(AttendanceCorrectionService.class),teaching,json),new TeachingController(teaching,json,new TeacherAttendanceWrite(sessions)),new AdminTeachingController(teaching,json),new UnifiedTimetableController(unified),new CourseScheduleController(personal,json))
                .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ApiBoundaryFilter("http://localhost:5173")).addInterceptors(new JwtInterceptor(jwt,sessions)).build();
        createClass(classA,"合成学院甲","合成班A",List.of(new TeachingService.Member("mock-2","合成学生甲",2L),new TeachingService.Member("mock-3","合成学生乙",3L)));
        createClass(classB,"合成学院甲","合成班B",List.of(new TeachingService.Member("mock-7","合成学生丙",7L)));
        createClass(classC,"合成学院乙","合成班C",List.of(new TeachingService.Member("mock-8","合成学生丁",8L)));
        createCourse(classA,4,"合成网络课","14:00","15:35");createCourse(classB,4,"合成处理器课","08:30","10:05");createCourse(classC,7,"合成设计课","16:40","17:25");
        send(1,post("/api/admin/teaching/grants"),new TeachingService.GrantInput(5L,"COUNSELOR",classA),200);
        send(1,post("/api/admin/teaching/grants"),new TeachingService.GrantInput(6L,"SECRETARY","合成学院甲"),200);
        lessonA=read(4,get("/api/teaching/lessons").param("view","TEACHER").param("from","2026-10-14").param("to","2026-10-14"),200).get(1).get("id").asString();
        send(2,put("/api/timetable/courses"),new CourseScheduleService.Input(0,"合成学期",LocalDate.of(2026,10,12),7,List.of(new CourseScheduleService.Course("合成网络课",3,null,null,List.of(1),"合成教室",5,6),new CourseScheduleService.Course("合成私有实验",3,null,null,List.of(1),"合成实验室",3,4))),200);
    }
    @AfterEach void close()throws Exception{if(context!=null)context.close();if(syntheticSchema!=null){if(!syntheticSchema.matches("attendance_synthetic_[a-f0-9]{32}"))throw new IllegalStateException();try(var c=source.getConnection();var statement=c.createStatement()){statement.execute("DROP DATABASE `"+syntheticSchema+"`");}}}
    AbstractMockHttpServletRequestBuilder<?> authenticated(long actor,AbstractMockHttpServletRequestBuilder<?> request){return request.header("Authorization","Bearer "+tokens.get(actor));}
    JsonNode read(long actor,AbstractMockHttpServletRequestBuilder<?> request,int status) throws Exception {
        var result=mvc.perform(authenticated(actor,request)).andExpect(status().is(status)).andExpect(header().string("Cache-Control","no-store")).andReturn();
        String body=result.getResponse().getContentAsString();return body.isBlank()?null:json.readTree(body);
    }
    JsonNode send(long actor,MockHttpServletRequestBuilder request,Object data,int status) throws Exception {return read(actor,request.contentType("application/json").content(json.writeValueAsString(data)),status);}
    void createClass(String id,String college,String name,List<TeachingService.Member> members) throws Exception {send(1,post("/api/admin/teaching/classes"),new TeachingService.ClassInput(id,college,name,members),200);}
    void createCourse(String classId,long teacher,String name,String start,String end) throws Exception {send(1,post("/api/admin/teaching/courses"),new TeachingService.CourseInput(UUID.randomUUID().toString(),classId,teacher,name,"合成学期",LocalDate.of(2026,10,12),3,start,end,List.of(1),"合成教室"),200);}
    JsonNode week(long actor,String view) throws Exception {return read(actor,get("/api/timetable/unified").param("monday","2026-10-12").param("view",view),200);}
    JsonNode detail(long actor,String view) throws Exception {return read(actor,get("/api/teaching/lessons/"+lessonA).param("view",view),200);}
    List<TeachingService.Mark> marks(JsonNode detail,String status) {List<TeachingService.Mark> out=new ArrayList<>();for(JsonNode e:detail.get("entries"))out.add(new TeachingService.Mark(e.get("studentId").asString(),status));return out;}

    String corrections(){return "/api/teaching/lessons/"+lessonA+"/corrections";}
    AttendanceCorrectionService.Request application(int version,String status){return new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),version,status,"合成核对原因");}
    JsonNode requests(long user,String view)throws Exception{return read(user,get(corrections()).param("view",view),200);}
    JsonNode attention(long user,String view)throws Exception{return read(user,get("/api/teaching/attention").param("view",view).param("from","2026-10-12").param("to","2026-10-18"),200);}
    void started(){clock.value=Instant.parse("2026-10-14T06:02:00Z");}
    @Test void studentRequestApprovalAndExactReplayPreserveAuditedRecords()throws Exception{
        started();var request=application(0,"LATE");send(2,post(corrections()),request,200);
        send(2,post(corrections()),request,200);assertEquals(1,requests(2,"STUDENT").get("total").asInt());
        assertEquals("UNKNOWN",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals(0,requests(3,"STUDENT").get("total").asInt());
        send(3,post(corrections()),request,409);send(2,post(corrections()),application(0,"ABSENT"),409);
        var decision=new AttendanceCorrectionService.Review(0,true,"合成教师已核实迟到");
        send(4,post(corrections()+"/"+request.requestId()+"/review"),decision,200);
        send(4,post(corrections()+"/"+request.requestId()+"/review"),decision,200);
        assertEquals("LATE",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=?",Integer.class,lessonA));
        assertEquals(0,requests(2,"STUDENT").get("pendingTotal").asInt());
        assertEquals("APPROVED",read(2,get(corrections()+"/"+request.requestId()).param("view","STUDENT"),200).get("status").asString());
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(1,false,"另一结论"),409);
    }
    @Test void anonymousCrossSchoolClassAndReadOnlyRolesCannotRequestOrReview()throws Exception{
        started();var request=application(0,"LATE");send(2,post(corrections()),request,200);
        mvc.perform(get(corrections()).param("view","STUDENT")).andExpect(status().isUnauthorized());
        for(long actor:new long[]{3,5,6})send(actor,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"模拟核验"),403);
        send(8,post(corrections()),application(0,"ON_TIME"),404);
        read(9,get(corrections()).param("view","STUDENT"),403);
        read(7,get(corrections()).param("view","TEACHER"),404);
        read(3,get(corrections()+"/"+request.requestId()).param("view","STUDENT"),404);
        assertEquals(1,requests(5,"COUNSELOR").get("total").asInt());
        send(2,post(corrections()).contentType("application/json"),Map.of("requestId",UUID.randomUUID().toString(),"lessonRevision",0,"requestedStatus","LATE","reason","合成","studentId","forged"),400);
    }
    @Test void staleAttendanceNeverGetsOverwrittenAndRejectionDoesNotChangeAttendance()throws Exception{
        started();var request=application(0,"LATE");send(2,post(corrections()),request,200);
        var detail=detail(4,"TEACHER");send(4,put("/api/teaching/lessons/"+lessonA+"/attendance"),new TeachingService.RollCall(0,marks(detail,"ABSENT"),"",true),200);
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"模拟核验"),409);
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(1,true,"模拟核验"),409);
        assertEquals("ABSENT",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(1,false,"原记录已调整，已联系学生"),200);
        assertEquals("ABSENT",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals("REJECTED",requests(2,"STUDENT").get("items").get(0).get("status").asString());
    }
    @Test void failedAuditWriteRollsBackAttendanceAndRequestDecisionTogether()throws Exception{
        started();var request=application(0,"LATE");send(2,post(corrections()),request,200);
        db.execute("ALTER TABLE teaching_attendance_audit ADD CONSTRAINT closure_fail CHECK(new_status<>'LATE')");
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"模拟核验"),500);
        assertEquals("UNKNOWN",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals("PENDING",requests(2,"STUDENT").get("items").get(0).get("status").asString());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    @Test void unfinishedAndCorrectionAttentionIsScopedAndDisappearsOnlyAfterResolution()throws Exception{
        clock.value=Instant.parse("2026-10-14T02:05:00Z");
        assertEquals(1,attention(4,"TEACHER").get("overdueLessons").asInt());
        assertEquals(0,attention(5,"COUNSELOR").get("total").asInt());
        started();var request=application(0,"LATE");send(2,post(corrections()),request,200);
        var teacher=attention(4,"TEACHER");assertEquals(2,teacher.get("total").asInt());assertEquals(1,teacher.get("pendingRequests").asInt());
        assertEquals(1,attention(5,"COUNSELOR").get("total").asInt());
        assertEquals(1,attention(6,"SECRETARY").get("pendingRequests").asInt());
        assertEquals(0,attention(7,"TEACHER").get("total").asInt());
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"迟到已核实"),200);
        assertEquals(0,attention(5,"COUNSELOR").get("total").asInt());
        clock.value=Instant.parse("2026-10-14T08:00:00Z");assertEquals(1,attention(5,"COUNSELOR").get("overdueLessons").asInt());
        var roster=detail(4,"TEACHER");send(4,put("/api/teaching/lessons/"+lessonA+"/attendance"),new TeachingService.RollCall(1,marks(roster,"ON_TIME"),"合成核实",true),409);
        assertEquals(1,attention(5,"COUNSELOR").get("overdueLessons").asInt(),"ended roll calls remain for administrator audited correction");
        read(2,get("/api/teaching/attention").param("view","STUDENT").param("from","2026-10-12").param("to","2026-10-18"),403);
    }
    @Test void futureCanceledWithdrawnAndRevokedBoundariesRemainClosed()throws Exception{
        send(2,post(corrections()),application(0,"ON_TIME"),409);
        started();var request=application(0,"LATE");send(2,post(corrections()),request,200);
        String student=detail(2,"STUDENT").get("entries").get(0).get("studentId").asString();
        db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?",lessonA,student);
        read(2,get(corrections()).param("view","STUDENT"),404);
        read(4,get(corrections()+"/"+request.requestId()).param("view","TEACHER"),404);
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"模拟核验"),404);
        assertEquals(0,attention(5,"COUNSELOR").get("pendingRequests").asInt());
        db.update("UPDATE teaching_attendance_scopes SET withdrawn=FALSE WHERE lesson_id=? AND student_id=?",lessonA,student);
        db.update("UPDATE users SET status=0 WHERE id=4");send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"模拟核验"),403);
        db.update("UPDATE users SET status=1 WHERE id=4");send(1,post("/api/admin/teaching/lessons/"+lessonA+"/cancel").param("revision","0"),null,200);
        send(4,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(1,true,"模拟核验"),409);
        assertEquals(0,attention(5,"COUNSELOR").get("total").asInt());
    }
    @Test void repeatedPendingRequestsAreSerializedAndMalformedFieldsRejected()throws Exception{
        started();var one=application(0,"LATE");var two=application(0,"ABSENT");
        var tasks=Executors.newFixedThreadPool(2);try{
            var first=tasks.submit(()->mvc.perform(authenticated(2,post(corrections())).contentType("application/json").content(json.writeValueAsString(one))).andReturn().getResponse().getStatus());
            var second=tasks.submit(()->mvc.perform(authenticated(2,post(corrections())).contentType("application/json").content(json.writeValueAsString(two))).andReturn().getResponse().getStatus());
            assertEquals(Set.of(200,409),Set.of(first.get(),second.get()));
        }finally{tasks.shutdownNow();}
        assertEquals(1,requests(2,"STUDENT").get("pendingTotal").asInt());
        send(3,post(corrections()),new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),0,"UNKNOWN","模拟"),400);
        send(3,post(corrections()),new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),0,"LATE"," "),400);
        read(4,get(corrections()).param("view","TEACHER").param("page","-1"),400);
        read(4,get("/api/teaching/attention").param("view","TEACHER").param("from","2026-10-01").param("to","2026-12-01"),400);
    }
    @Test void additiveMigrationIsRepeatableWithoutRewritingAttendanceOrRequests()throws Exception{
        started();send(2,post(corrections()),application(0,"LATE"),200);
        for(String sql:Files.readString(Path.of("../deploy/migrations/2026-11-03-attendance-corrections.sql")).split(";"))if(!sql.isBlank())db.execute(sql);
        assertEquals(1,requests(2,"STUDENT").get("total").asInt());assertEquals("UNKNOWN",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
    }

    AttendanceCorrectionService.Request leaveRequest(){return new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),0,"EXCUSED","合成请假原因","LEAVE");}
    AbstractMockHttpServletRequestBuilder<?> leaveMultipart(AttendanceCorrectionService.Request input) throws Exception {
        return multipart(corrections()).file(LeaveEvidenceFixtures.png()).param("application",json.writeValueAsString(input));
    }
    JsonNode sendLeave(long actor,AttendanceCorrectionService.Request input,int code) throws Exception {
        return read(actor,leaveMultipart(input),code);
    }

    @Test void teacherRecordsOfflineLeaveThroughoutTheRollCallWindowWithoutCreatingAnOnlineApproval() throws Exception {
        var lesson = detail(4, "TEACHER").get("lesson");
        var start = Instant.parse(lesson.get("startsAt").asString());
        var end = Instant.parse(lesson.get("endsAt").asString());
        String first = detail(2, "STUDENT").get("entries").get(0).get("studentId").asString();
        String second = detail(3, "STUDENT").get("entries").get(0).get("studentId").asString();
        String attendance = "/api/teaching/lessons/" + lessonA + "/attendance";
        var markFirst = new TeachingService.RollCall(0, List.of(new TeachingService.Mark(first, "EXCUSED")), "", false);
        clock.value = start.minusSeconds(301);
        send(4, put(attendance), markFirst, 409);
        clock.value = start.minusSeconds(300);
        send(7, put(attendance), markFirst, 404);
        assertEquals("UNKNOWN", detail(2, "STUDENT").get("entries").get(0).get("status").asString());
        send(4, put(attendance), markFirst, 200);
        var recorded = detail(2, "STUDENT").get("entries").get(0);
        assertEquals("EXCUSED", recorded.get("status").asString());
        assertFalse(recorded.get("leaveApproved").asBoolean());
        assertEquals("PENDING", recorded.get("offlineLeaveState").asString());
        assertEquals(0, requests(2, "STUDENT").get("total").asInt());
        assertEquals("任课教师登记线下请假", db.queryForObject(
                "SELECT reason FROM teaching_attendance_audit WHERE lesson_id=? AND student_id=? AND actor_id=4",
                String.class, lessonA, first));

        clock.value = end.minusSeconds(1);
        assertTrue(detail(4, "TEACHER").get("canMark").asBoolean());
        send(4, put(attendance), new TeachingService.RollCall(1,
                List.of(new TeachingService.Mark(second, "EXCUSED")), "", true), 200);
        var last = detail(4, "TEACHER").get("lesson");
        assertEquals(2, last.get("counts").get("excused").asInt());
        assertEquals(0, last.get("counts").get("absent").asInt());
        assertTrue(last.get("finalized").asBoolean());
        clock.value = end;
        send(4, put(attendance), new TeachingService.RollCall(2,
                List.of(new TeachingService.Mark(second, "ON_TIME")), "重新核对", false), 409);
        assertEquals("EXCUSED", detail(3, "STUDENT").get("entries").get(0).get("status").asString());
    }

    @Test void authorizedStatisticsCanVerifyAndCorrectAnOfflineLeaveWithReplayAndAudit() throws Exception {
        var lesson = detail(4, "TEACHER").get("lesson");
        String first = detail(2, "STUDENT").get("entries").get(0).get("studentId").asString();
        String second = detail(3, "STUDENT").get("entries").get(0).get("studentId").asString();
        String attendance = "/api/teaching/lessons/" + lessonA + "/attendance";
        String review = attendance + "/offline-leave/" + first + "/review";
        var confirm = new TeachingService.OfflineLeaveReview(1, "SECRETARY", TeachingService.OfflineLeaveDecision.CONFIRM, "", UUID.randomUUID().toString());
        var withoutReason = new TeachingService.OfflineLeaveReview(1, "SECRETARY", TeachingService.OfflineLeaveDecision.ABSENT, " ", UUID.randomUUID().toString());
        var absent = new TeachingService.OfflineLeaveReview(2, "COUNSELOR", TeachingService.OfflineLeaveDecision.ABSENT, "核实没有请假", UUID.randomUUID().toString());
        clock.value = Instant.parse(lesson.get("startsAt").asString()).minusSeconds(60);
        send(4, put(attendance), new TeachingService.RollCall(0,
                List.of(new TeachingService.Mark(first, "EXCUSED")), "", false), 200);
        send(2, post(review), confirm, 403);
        send(4, post(review), confirm, 403);
        send(6, post(review), withoutReason, 400);
        send(6, post(review), new TeachingService.OfflineLeaveReview(1, "SECRETARY", TeachingService.OfflineLeaveDecision.ABSENT, "核实没有请假", UUID.randomUUID().toString()), 409);
        assertEquals("PENDING", detail(2, "STUDENT").get("entries").get(0).get("offlineLeaveState").asString());

        clock.value = Instant.parse(lesson.get("endsAt").asString()).plusSeconds(60);
        var verified = send(6, post(review), confirm, 200);
        assertEquals(2, verified.get("revision").asInt());
        assertEquals("CONFIRMED", verified.get("offlineLeaveState").asString());
        assertEquals(verified, send(6, post(review), confirm, 200));
        assertEquals("CONFIRMED", detail(2, "STUDENT").get("entries").get(0).get("offlineLeaveState").asString());
        send(5, post(review), new TeachingService.OfflineLeaveReview(1, "COUNSELOR", TeachingService.OfflineLeaveDecision.ABSENT, "旧名单", UUID.randomUUID().toString()), 409);
        send(5, post(attendance + "/offline-leave/" + second + "/review"), absent, 409);

        var corrected = send(5, post(review), absent, 200);
        assertEquals("ABSENT", corrected.get("status").asString());
        assertEquals(3, corrected.get("revision").asInt());
        assertEquals(corrected, send(5, post(review), absent, 200));
        assertEquals("ABSENT", detail(2, "STUDENT").get("entries").get(0).get("status").asString());
        assertEquals("UNKNOWN", detail(3, "STUDENT").get("entries").get(0).get("status").asString());
        assertEquals(1, detail(4, "TEACHER").get("lesson").get("counts").get("absent").asInt());
        assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND student_id=?", Integer.class, lessonA, first));
        assertEquals("统计端核实未请假 · 核实没有请假", db.queryForObject("SELECT reason FROM teaching_attendance_audit WHERE id=?", String.class, absent.requestId()));
    }

    @Test void singleLessonEvidenceIsMandatoryPrivateAndDownloadedAsAnAttachment() throws Exception {
        var request=leaveRequest();
        send(2,post(corrections()),request,400);
        assertEquals(0,requests(2,"STUDENT").get("total").asInt());
        var invalid=new org.springframework.mock.web.MockMultipartFile("files","普通文本.png","image/png",new byte[]{1,2,3,4});
        read(2,multipart(corrections()).file(invalid).param("application",json.writeValueAsString(request)),400);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_leave_attachments",Integer.class));
        sendLeave(2,request,200);
        var route=corrections()+"/"+request.requestId()+"/attachments";
        var files=read(5,get(route).param("view","COUNSELOR"),200);
        assertEquals(1,files.size());assertEquals("合成证明.png",files.get(0).get("name").asString());
        String fileRoute=route+"/"+files.get(0).get("id").asString();
        var result=mvc.perform(authenticated(2,get(fileRoute).param("view","STUDENT")))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(header().string("X-Content-Type-Options","nosniff"))
                .andExpect(header().string("Content-Security-Policy","sandbox")).andReturn().getResponse();
        assertTrue(result.getHeader("Content-Disposition").startsWith("attachment"));
        assertArrayEquals(LeaveEvidenceFixtures.png().getBytes(),result.getContentAsByteArray());
        read(3,get(fileRoute).param("view","STUDENT"),404);
        read(4,get(fileRoute).param("view","TEACHER"),403);
        read(6,get(fileRoute).param("view","SECRETARY"),403);
    }
    @Test void futureLeaveFlowsThroughCounselorToStudentTeacherAndCalendar()throws Exception{
        var request=leaveRequest();var created=sendLeave(2,request,200);
        assertEquals("LEAVE",created.get("kind").asString());sendLeave(2,request,200);
        assertEquals("UNKNOWN",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals(1,attention(4,"TEACHER").get("pendingRequests").asInt());
        assertFalse(detail(4,"TEACHER").get("canMark").asBoolean());
        send(4,put("/api/teaching/lessons/"+lessonA+"/attendance"),new TeachingService.RollCall(0,marks(detail(4,"TEACHER"),"ON_TIME"),"",false),409);
        var decision=new AttendanceCorrectionService.Review(0,true,"合成导员核实请假","COUNSELOR");
        send(5,post(corrections()+"/"+request.requestId()+"/review"),decision,200);
        send(5,post(corrections()+"/"+request.requestId()+"/review"),decision,200);
        assertEquals("EXCUSED",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals("UNKNOWN",detail(3,"STUDENT").get("entries").get(0).get("status").asString());
        var teacher=detail(4,"TEACHER");assertEquals(1,teacher.get("lesson").get("revision").asInt());assertFalse(teacher.get("lesson").get("finalized").asBoolean());
        assertEquals(1,teacher.get("lesson").get("counts").get("excused").asInt());
        assertEquals(1,detail(5,"COUNSELOR").get("lesson").get("counts").get("excused").asInt());
        JsonNode calendarEntry=null;for(var entry:week(2,"STUDENT").get("entries"))if(lessonA.equals(entry.path("lessonId").asString()))calendarEntry=entry;
        assertNotNull(calendarEntry);assertEquals("EXCUSED",calendarEntry.get("attendance").asString());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND actor_id=5 AND new_status='EXCUSED'",Integer.class,lessonA));
        assertEquals(0,attention(4,"TEACHER").get("pendingRequests").asInt());
    }
    @Test void approvedLeaveIsLockedWhileOtherStudentsStillSaveWithOneMark()throws Exception{
        var request=leaveRequest();sendLeave(2,request,200);
        send(5,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"合成核验","COUNSELOR"),200);
        var teacher=detail(4,"TEACHER");String student=detail(2,"STUDENT").get("entries").get(0).get("studentId").asString();
        assertTrue(detail(2,"STUDENT").get("entries").get(0).get("leaveApproved").asBoolean());
        assertFalse(detail(3,"STUDENT").get("entries").get(0).get("leaveApproved").asBoolean());
        started();
        send(6, post("/api/teaching/lessons/"+lessonA+"/attendance/offline-leave/"+student+"/review"),
                new TeachingService.OfflineLeaveReview(1, "SECRETARY", TeachingService.OfflineLeaveDecision.ABSENT, "合成核对", UUID.randomUUID().toString()), 409);
        send(4,put("/api/teaching/lessons/"+lessonA+"/attendance"),new TeachingService.RollCall(1,List.of(new TeachingService.Mark(student,"ABSENT")),"合成点名",false),409);
        assertEquals("EXCUSED",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        String other=detail(3,"STUDENT").get("entries").get(0).get("studentId").asString();
        send(4,put("/api/teaching/lessons/"+lessonA+"/attendance"),new TeachingService.RollCall(1,List.of(new TeachingService.Mark(other,"ON_TIME")),"合成点名",true),200);
        assertTrue(detail(4,"TEACHER").get("lesson").get("finalized").asBoolean());
    }
    @Test void futureLeaveRejectionChangesOnlyTheRequest()throws Exception{
        var request=leaveRequest();sendLeave(2,request,200);
        var review=new AttendanceCorrectionService.Review(0,false,"合成依据不足","COUNSELOR");
        send(5,post(corrections()+"/"+request.requestId()+"/review"),review,200);send(5,post(corrections()+"/"+request.requestId()+"/review"),review,200);
        var own=detail(2,"STUDENT");assertEquals("UNKNOWN",own.get("entries").get(0).get("status").asString());assertEquals(0,own.get("lesson").get("revision").asInt());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    @Test void leaveKindsCannotTurnFutureCorrectionsIntoArbitraryAttendance()throws Exception{
        for(String state:List.of("ON_TIME","LATE","ABSENT","EARLY_LEAVE"))send(2,post(corrections()),new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),0,state,"合成原因","LEAVE"),400);
        send(2,post(corrections()),application(0,"EXCUSED"),400);
        send(2,post(corrections()),new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),0,"EXCUSED","合成原因","ADMIN"),400);
        var request=leaveRequest();sendLeave(2,request,200);
        send(2,post(corrections()),new AttendanceCorrectionService.Request(request.requestId(),0,"EXCUSED",request.reason(),"CORRECTION"),409);
        assertEquals(1,requests(2,"STUDENT").get("pendingTotal").asInt());
    }
    @Test void futureLeaveReviewRetainsTeacherSchoolAndStudentBoundaries()throws Exception{
        var request=leaveRequest();sendLeave(2,request,200);var review=new AttendanceCorrectionService.Review(0,true,"合成核验","COUNSELOR");
        for(long actor:new long[]{1,2,3,4,6})send(actor,post(corrections()+"/"+request.requestId()+"/review"),review,403);
        send(7,post(corrections()+"/"+request.requestId()+"/review"),review,403);
        send(9,post(corrections()+"/"+request.requestId()+"/review"),review,403);
        read(3,get(corrections()+"/"+request.requestId()).param("view","STUDENT"),404);
        String student=detail(2,"STUDENT").get("entries").get(0).get("studentId").asString();
        db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?",lessonA,student);
        send(5,post(corrections()+"/"+request.requestId()+"/review"),review,404);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    @Test void failedLeaveAuditRollsBackDecisionAttendanceAndRevision()throws Exception{
        var request=leaveRequest();sendLeave(2,request,200);
        db.execute("ALTER TABLE teaching_attendance_audit ADD CONSTRAINT leave_fail CHECK(new_status<>'EXCUSED')");
        send(5,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"合成核验","COUNSELOR"),500);
        assertEquals("PENDING",requests(2,"STUDENT").get("items").get(0).get("status").asString());
        var own=detail(2,"STUDENT");assertEquals("UNKNOWN",own.get("entries").get(0).get("status").asString());assertEquals(0,own.get("lesson").get("revision").asInt());
    }
    @Test void canceledOrCompletedLessonRejectsNewLeaveWhileCompletedCorrectionRemainsAvailable()throws Exception{
        clock.value=Instant.parse("2026-10-14T08:00:00Z");send(2,post(corrections()),leaveRequest(),409);
        send(2,post(corrections()),application(0,"LATE"),200);
        clock.value=Instant.parse("2026-10-14T04:00:00Z");var request=leaveRequest();sendLeave(3,request,200);
        send(1,post("/api/admin/teaching/lessons/"+lessonA+"/cancel").param("revision","0"),null,200);
        send(5,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(1,true,"合成核验","COUNSELOR"),409);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    @Test void parallelLeaveRequestsKeepOnePendingSlotAndDoNotMarkAttendance()throws Exception{
        var one=leaveRequest();var two=leaveRequest();var tasks=Executors.newFixedThreadPool(2);
        try{
            var a=tasks.submit(()->mvc.perform(authenticated(2,leaveMultipart(one))).andReturn().getResponse().getStatus());
            var b=tasks.submit(()->mvc.perform(authenticated(2,leaveMultipart(two))).andReturn().getResponse().getStatus());
            assertEquals(Set.of(200,409),Set.of(a.get(),b.get()));
        }finally{tasks.shutdownNow();}
        assertEquals(1,requests(2,"STUDENT").get("pendingTotal").asInt());assertEquals("UNKNOWN",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
    }

    JsonNode inbox(long user,String view,String state)throws Exception{return read(user,get("/api/teaching/requests").param("view",view).param("state",state),200);}
    @Test void scopedInboxDeliversFutureRequestsAndBothApprovalAndRejectionResults()throws Exception{
        // A future lesson must be discoverable without changing week filters.
        db.update("UPDATE teaching_lessons SET starts_at=?,ends_at=? WHERE id=?",java.sql.Timestamp.from(Instant.parse("2026-11-30T06:00:00Z")),java.sql.Timestamp.from(Instant.parse("2026-11-30T07:35:00Z")),lessonA);
        var first=leaveRequest();sendLeave(2,first,200);
        var second=leaveRequest();sendLeave(3,second,200);
        assertEquals(2,inbox(5,"COUNSELOR","PENDING").get("total").asInt());
        assertEquals(1,inbox(2,"STUDENT","ALL").get("total").asInt());
        assertEquals(0,inbox(7,"TEACHER","ALL").get("total").asInt());
        assertEquals(2,inbox(4,"TEACHER","ALL").get("total").asInt());
        assertFalse(inbox(4,"TEACHER","ALL").get("items").get(0).get("canReview").asBoolean());
        assertEquals(0,inbox(4,"TEACHER","PENDING").get("total").asInt());
        send(4,post(corrections()+"/"+first.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"越权审批"),403);
        send(5,post(corrections()+"/"+first.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"同意请假","COUNSELOR"),200);
        send(5,post(corrections()+"/"+second.requestId()+"/review"),new AttendanceCorrectionService.Review(0,false,"材料不足","COUNSELOR"),409);
        send(5,post(corrections()+"/"+second.requestId()+"/review"),new AttendanceCorrectionService.Review(1,false,"材料不足","COUNSELOR"),200);
        assertEquals("APPROVED",inbox(2,"STUDENT","ALL").get("items").get(0).get("request").get("status").asString());
        assertEquals("REJECTED",inbox(3,"STUDENT","ALL").get("items").get(0).get("request").get("status").asString());
        Set<String> results=new HashSet<>();for(var row:inbox(4,"TEACHER","ALL").get("items"))results.add(row.get("request").get("status").asString());
        assertEquals(Set.of("APPROVED","REJECTED"),results);assertEquals(0,inbox(5,"COUNSELOR","PENDING").get("total").asInt());
        assertEquals("EXCUSED",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals("UNKNOWN",detail(3,"STUDENT").get("entries").get(0).get("status").asString());
        read(9,get("/api/teaching/requests").param("view","COUNSELOR"),403);
        read(5,get("/api/teaching/requests").param("view","COUNSELOR").param("size","200"),400);
    }
    @Test void counselorAssignmentRevocationUsesTheStudentsMainClassInMixedLessons()throws Exception{
        String student=detail(2,"STUDENT").get("entries").get(0).get("studentId").asString();
        db.update("DELETE FROM teaching_grants WHERE user_id=5");
        send(2,post(corrections()),leaveRequest(),409);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests",Integer.class));
        send(1,post("/api/admin/teaching/grants"),new TeachingService.GrantInput(5L,"COUNSELOR",classB),200);
        send(2,post(corrections()),leaveRequest(),409);
        // Captured attendance affiliation can differ from the student's current class.
        db.update("UPDATE teaching_attendance_scopes SET admin_class_id=? WHERE lesson_id=? AND student_id=?",classB,lessonA,student);
        send(2,post(corrections()),leaveRequest(),409);
        db.update("DELETE FROM teaching_grants WHERE user_id=5");
        send(1,post("/api/admin/teaching/grants"),new TeachingService.GrantInput(5L,"COUNSELOR",classA),200);
        var request=leaveRequest();sendLeave(2,request,200);
        assertEquals(1,inbox(5,"COUNSELOR","PENDING").get("total").asInt());
        db.update("DELETE FROM teaching_grants WHERE user_id=5");
        send(1,post("/api/admin/teaching/grants"),new TeachingService.GrantInput(5L,"COUNSELOR",classB),200);
        assertEquals(0,inbox(5,"COUNSELOR","PENDING").get("total").asInt());
        send(5,post(corrections()+"/"+request.requestId()+"/review"),new AttendanceCorrectionService.Review(0,true,"越班审批","COUNSELOR"),404);
        assertEquals("PENDING",requests(2,"STUDENT").get("items").get(0).get("status").asString());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    @Test void concurrentCounselorDecisionsHaveOneOutcomeAndPreserveAudit()throws Exception{
        var request=leaveRequest();sendLeave(2,request,200);
        var executor=Executors.newFixedThreadPool(2);
        try{
            var approved=new AttendanceCorrectionService.Review(0,true,"同意请假","COUNSELOR");
            var rejected=new AttendanceCorrectionService.Review(0,false,"资料不足","COUNSELOR");
            var one=executor.submit(()->sendStatus(5,request.requestId(),approved));
            var two=executor.submit(()->sendStatus(5,request.requestId(),rejected));
            assertEquals(Set.of(200,409),Set.of(one.get(),two.get()));
        }finally{executor.shutdownNow();}
        var item=requests(2,"STUDENT").get("items").get(0);boolean approved="APPROVED".equals(item.get("status").asString());
        assertEquals(approved?"EXCUSED":"UNKNOWN",detail(2,"STUDENT").get("entries").get(0).get("status").asString());
        assertEquals(approved?1:0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
    }
    int sendStatus(long actor,String id,AttendanceCorrectionService.Review review)throws Exception{return mvc.perform(authenticated(actor,post(corrections()+"/"+id+"/review")).contentType("application/json").content(json.writeValueAsString(review))).andReturn().getResponse().getStatus();}

}
