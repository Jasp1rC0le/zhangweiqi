package com.campusai.controller;

import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.security.*;
import com.campusai.teaching.*;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Timeout(30)
class TeachingAnalyticsHttpTest {
 @Configuration @EnableTransactionManagement(proxyTargetClass=true) static class Tx{}
 JdbcTemplate db;ObjectMapper json;TeachingService teaching;MockMvc mvc;AnnotationConfigApplicationContext context;String mysqlSchema;
 AtomicReference<Instant> now=new AtomicReference<>(Instant.parse("2026-11-04T01:20:00Z"));
 Clock clock=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return now.get();}};
 Map<Long,String> tokens=new HashMap<>();String classA=UUID.randomUUID().toString(),classB=UUID.randomUUID().toString(),course,lesson,past,future,own,unregistered,transferred,other;
 @BeforeEach void setup()throws Exception {
  String url="jdbc:h2:mem:analytics"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1",user="sa",password="";
  if("true".equals(System.getenv("ZHONGDE_MYSQL"))){String port=System.getenv("ZHONGDE_MYSQL_PORT");assertNotNull(port);assertTrue(port.matches("[0-9]{4,5}"));user=System.getenv("ZHONGDE_MYSQL_USER");password=System.getenv("ZHONGDE_MYSQL_PASSWORD");mysqlSchema="zhongde_analytics_synthetic_"+UUID.randomUUID().toString().replace("-","");try(var c=java.sql.DriverManager.getConnection("jdbc:mysql://127.0.0.1:"+port+"/",user,password);var s=c.createStatement()){s.execute("CREATE DATABASE `"+mysqlSchema+"` CHARACTER SET utf8mb4");}url="jdbc:mysql://127.0.0.1:"+port+"/"+mysqlSchema+"?serverTimezone=Asia/Shanghai";}
  var ds=new DriverManagerDataSource(url,user,password);db=new JdbcTemplate(ds);json=new ObjectMapper();db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,role VARCHAR(16),status INT,nickname VARCHAR(100),username VARCHAR(100))");
  for(long id=1;id<=9;id++)db.update("INSERT INTO users VALUES(?,?,?,?,?,?)",id,id==9?2:1,id==1||id==9?"ADMIN":"STUDENT",1,"合成用户"+id,"analytics"+id);
  for(String file:List.of("2026-10-14-teaching-attendance.sql","2026-10-15-teaching-identities.sql","2026-10-15-teaching-rosters.sql","2026-11-03-attendance-corrections.sql"))for(String sql:Files.readString(Path.of("../deploy/migrations/"+file)).split(";"))if(!sql.isBlank())db.execute(sql);
  LeaveEvidenceFixtures.install(db);
  context=new AnnotationConfigApplicationContext();context.register(Tx.class);context.registerBean(PlatformTransactionManager.class,()->new DataSourceTransactionManager(ds));context.registerBean(TeachingIdentityService.class,()->new TeachingIdentityService(db,true,clock));context.registerBean(TeachingService.class,()->new TeachingService(db,json,true,clock,context.getBean(TeachingIdentityService.class),100,1000,0,true));context.registerBean(TeachingAnalyticsService.class,()->new TeachingAnalyticsService(db,context.getBean(TeachingService.class),false));context.registerBean(TeachingAdminCorrectionService.class,()->new TeachingAdminCorrectionService(db,clock));context.registerBean(AttendanceCorrectionService.class,()->new AttendanceCorrectionService(db,context.getBean(TeachingService.class),clock));context.registerBean(com.campusai.teaching.DayLeaveService.class,()->new com.campusai.teaching.DayLeaveService(db,context.getBean(TeachingService.class),clock));context.refresh();teaching=context.getBean(TeachingService.class);
  for(long id:List.of(2L,3L,6L,7L,8L))db.update("INSERT INTO teaching_identities VALUES(?,?,?,?,?,0,'合成独立核验',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",UUID.randomUUID().toString(),1,id,id==6?"COUNSELOR":id==7?"SECRETARY":"TEACHER",id==8?"PENDING":"APPROVED");
  teaching.createClass(1,new TeachingService.ClassInput(classA,"合成甲学院","合成甲班",List.of(new TeachingService.Member("A-1","合成甲",4L),new TeachingService.Member("A-2","合成未注册",null),new TeachingService.Member("A-3","合成转班",null))));
  teaching.createClass(1,new TeachingService.ClassInput(classB,"合成乙学院","合成乙班",List.of(new TeachingService.Member("B-1","合成乙",5L))));
  own=student("A-1");unregistered=student("A-2");transferred=student("A-3");other=student("B-1");course=UUID.randomUUID().toString();
  teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,classA,2L,"合成合班课程","合成学期",LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(9,10),"合成教室"),"合成甲班 / 合成乙班",List.of(own,unregistered,transferred,other)));
  String previousCourse=UUID.randomUUID().toString();teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(previousCourse,classA,2L,"合成前一日课程","合成学期",LocalDate.of(2026,9,7),2,"08:30","10:05",List.of(9),"合成教室"),"合成甲班",List.of(own,unregistered)));
  teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(UUID.randomUUID().toString(),classB,3L,"合成未开课程","合成学期",LocalDate.of(2026,9,7),3,"14:00","15:35",List.of(9),"合成教室"),"合成乙班",List.of(other)));
  lesson=db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at LIMIT 1",String.class,course);future=db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at DESC LIMIT 1",String.class,course);past=db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,previousCourse);
  set(past,own,"ABSENT");set(past,unregistered,"ON_TIME");set(lesson,own,"ON_TIME");set(lesson,transferred,"EXCUSED");set(lesson,other,"ABSENT");
  // Model captured historical affiliation. Current academic affiliation must not rewrite the past.
  db.update("UPDATE teaching_students SET class_id=? WHERE id=?",classB,transferred);db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?",future,transferred);
  db.update("INSERT INTO teaching_grants VALUES(1,6,'COUNSELOR',?)",classA);db.update("INSERT INTO teaching_grants VALUES(1,7,'SECRETARY','合成甲学院')");
  byte[] key=new byte[64];new java.security.SecureRandom().nextBytes(key);var jwt=new JwtService(Base64.getEncoder().encodeToString(key),"true".equals(System.getenv("ZHONGDE_ANALYTICS_PREVIEW"))?600000:60000);var sessions=mock(AuthSessionService.class);
  for(long id=1;id<=9;id++){User u=new User();u.setId(id);u.setSchoolId(id==9?2L:1L);u.setRole(id==1||id==9?"ADMIN":"STUDENT");u.setStatus(1);u.setUsername("analytics"+id);tokens.put(id,jwt.generateToken(u,"analytics-"+id));when(sessions.active("analytics-"+id,id,u.getRole())).thenReturn(true);}
  mvc=MockMvcBuilders.standaloneSetup(new DayLeaveController(context.getBean(com.campusai.teaching.DayLeaveService.class),json),new TeachingAnalyticsController(context.getBean(TeachingAnalyticsService.class),new AttendanceRegisterService(db,teaching,clock)),new TeachingController(teaching,json,new TeacherAttendanceWrite(sessions)),new TeachingAdminCorrectionController(context.getBean(TeachingAdminCorrectionService.class),json),new AttendanceCorrectionController(context.getBean(AttendanceCorrectionService.class),teaching,json)).setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ApiBoundaryFilter("true".equals(System.getenv("ZHONGDE_ANALYTICS_PREVIEW"))?System.getProperty("zhongde.preview.origin","http://127.0.0.1:43930"):"http://localhost:5173")).addInterceptors(new JwtInterceptor(jwt,sessions)).build();
 }
 String student(String number){return db.queryForObject("SELECT id FROM teaching_students WHERE student_number=?",String.class,number);}
 void set(String l,String s,String status){db.update("UPDATE teaching_attendance SET status=? WHERE lesson_id=? AND student_id=?",status,l,s);}
 @AfterEach void close()throws Exception {if(context!=null)context.close();if(mysqlSchema!=null){try(var c=db.getDataSource().getConnection();var s=c.createStatement()){s.execute("DROP DATABASE `"+mysqlSchema+"`");}}}
 @Test @Timeout(180) @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="ZHONGDE_ANALYTICS_PREVIEW",matches="true")
 void isolatedBrowserWorkflowPreview()throws Exception {
  if("true".equals(System.getenv("ZHONGDE_DAY_LEAVE_PREVIEW"))){
   db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN leave_type VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED'");db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN parent_leave_id VARCHAR(36)");db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods INT");
   for(String file:List.of("2026-11-13-day-leave-applications.sql","2026-11-13-roll-call-segments.sql"))for(String sql:Files.readString(Path.of("../deploy/migrations/"+file)).split(";"))if(!sql.isBlank())db.execute(sql);
   teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(UUID.randomUUID().toString(),classA,2L,"合成四节课","合成学期",LocalDate.of(2026,9,7),4,"08:30","11:55",List.of(9),"合成教室"),"合成甲班",List.of(own)));
  }
  // Only this test fixture, seeded entirely above, is exposed on loopback.
  var stop=new java.util.concurrent.CountDownLatch(1);
  var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
  server.createContext("/",exchange->{
   try{
    String path=exchange.getRequestURI().getPath();byte[] bytes;int status=200;
    if(path.equals("/qa/stop")){bytes="{}".getBytes();stop.countDown();}
    else if(path.equals("/qa/clock")&&exchange.getRequestMethod().equals("POST")){
     var input=json.readTree(exchange.getRequestBody().readNBytes(1000));var value=Instant.parse(input.get("now").asString());
     if(!List.of("2026-11-04T00:19:59Z","2026-11-04T00:20:00Z","2026-11-04T01:20:00Z","2026-11-04T16:00:00Z").contains(value.toString()))throw new IllegalArgumentException();
     now.set(value);bytes=json.writeValueAsBytes(Map.of("syntheticOnly",true,"now",value.toString()));
    }
    else if(path.equals("/qa/session")){
     long actor=Long.parseLong(exchange.getRequestURI().getQuery().replace("actor=",""));
     if(!List.of(1L,2L,3L,4L,6L,7L,8L,9L).contains(actor))throw new IllegalArgumentException();
     bytes=json.writeValueAsBytes(Map.of("token",tokens.get(actor),"user",Map.of("id",actor,"schoolId",actor==9?2:1,"role",actor==1||actor==9?"ADMIN":"STUDENT","status",1,"username","synthetic-"+actor,"nickname","合成验收身份"+actor)));
    }else if(path.equals("/qa/audit")){
     bytes=json.writeValueAsBytes(Map.of("entries",db.queryForList("SELECT actor_id,old_status,new_status,reason FROM teaching_attendance_audit"),"futureMarked",db.queryForObject("SELECT COUNT(*) FROM teaching_attendance WHERE lesson_id=? AND status<>'UNKNOWN'",Integer.class,future)));
    }else{
     var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(exchange.getRequestMethod()),exchange.getRequestURI());
     exchange.getRequestHeaders().forEach((key,values)->request.header(key,values.toArray()));
     request.content(exchange.getRequestBody().readNBytes(100001));
     var response=mvc.perform(request).andReturn().getResponse();status=response.getStatus();bytes=response.getContentAsByteArray();
     for(String header:response.getHeaderNames())if(!header.equalsIgnoreCase("Content-Length"))exchange.getResponseHeaders().set(header,response.getHeader(header));
    }
    exchange.getResponseHeaders().set("Content-Type","application/json");exchange.getResponseHeaders().set("Cache-Control","no-store");exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);
   }catch(Exception e){exchange.sendResponseHeaders(500,0);}finally{exchange.close();}
  });
  server.start();Files.createDirectories(Path.of("../.local"));Files.writeString(Path.of("../.local/combined-preview.json"),json.writeValueAsString(Map.of("port",server.getAddress().getPort(),"syntheticOnly",true)));System.out.println("COMBINED_SYNTHETIC_READY; ephemeral loopback, no real accounts or data");
  try{stop.await(3,java.util.concurrent.TimeUnit.MINUTES);}finally{server.stop(0);}
 }
 MockHttpServletRequestBuilder query(String endpoint,String view){return get("/api/teaching/analytics"+endpoint).param("view",view).param("from","2026-11-02").param("to","2026-11-11");}
 JsonNode send(long actor,AbstractMockHttpServletRequestBuilder<?> request,int code)throws Exception {var r=mvc.perform(request.header("Authorization","Bearer "+tokens.get(actor))).andReturn();if(r.getResponse().getStatus()!=code)throw new AssertionError("Expected HTTP "+code+" but got "+r.getResponse().getStatus(),r.getResolvedException());assertTrue(r.getResponse().getHeader("Cache-Control").contains("no-store"));return json.readTree(r.getResponse().getContentAsString());}
 @Test void majorTotalsJoinOnlyAuthorizedClassesAndStillAllowClassDrilldown()throws Exception {
  db.update("UPDATE teaching_classes SET name='25物联网工程(本)1班' WHERE id=?",classA);
  db.update("UPDATE teaching_classes SET name='2026级物联网工程（本科）2班',college='合成甲学院' WHERE id=?",classB);
  String unrelated=UUID.randomUUID().toString();
  teaching.createClass(1,new TeachingService.ClassInput(unrelated,"合成甲学院","25软件工程(本)1班",List.of(new TeachingService.Member("D-1","合成学生",null))));
  teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(UUID.randomUUID().toString(),unrelated,2L,"合成软件课","合成学期",LocalDate.of(2026,9,7),2,"14:00","15:35",List.of(9),"合成教室"),"合成软件班",List.of(student("D-1"))));
  assertTrue(send(1,query("/options","ADMIN"),200).toString().contains("物联网工程（本科）"));
  assertEquals(7,send(1,query("","ADMIN"),200).path("summary").path("expected").asInt());
  assertEquals(6,send(1,query("","ADMIN").param("majorClassId",classA),200).path("summary").path("expected").asInt());
  assertEquals(5,send(1,query("","ADMIN").param("majorClassId",classA).param("classId",classA),200).path("summary").path("expected").asInt());
  assertEquals(5,send(6,query("","COUNSELOR").param("majorClassId",classA),200).path("summary").path("expected").asInt());
  send(6,query("","COUNSELOR").param("majorClassId",classB),404);
  assertEquals(4,send(1,query("/students","ADMIN").param("majorClassId",classA),200).path("total").asInt());
 }
 @Test void aggregatesDeduplicateCombinedRostersAndKeepUnknownAndFutureOutOfAbsenceRates()throws Exception {
  var body=send(1,query("","ADMIN"),200);var summary=body.get("summary");assertEquals(6,summary.get("expected").asInt());assertEquals(5,summary.get("marked").asInt());assertEquals(2,summary.get("absent").asInt());assertEquals(1,summary.get("unmarked").asInt());assertEquals(40.0,summary.get("absence_rate").asDouble());assertEquals(2,summary.get("lessons").asInt());
  var trend=body.get("trend");assertEquals(10,trend.size());assertTrue(trend.get(0).get("absence_rate").isNull());assertEquals(50.0,trend.get(1).get("absence_rate").asDouble());assertEquals(33.3,trend.get(2).get("absence_rate").asDouble());assertEquals(0,trend.get(9).get("expected").asInt());
  var people=send(1,query("/students","ADMIN"),200);assertEquals(4,people.get("total").asInt());assertTrue(people.toString().contains("合成未注册"));
  var lessons=send(1,query("/lessons","ADMIN").param("lessonId",lesson),200);assertEquals(2,lessons.get("total").asInt());assertEquals(4,java.util.stream.StreamSupport.stream(lessons.get("items").spliterator(),false).mapToInt(x->x.get("expected").asInt()).sum());
  var notStarted=send(3,query("","TEACHER"),200).get("summary");assertEquals(0,notStarted.get("expected").asInt());assertTrue(notStarted.get("absence_rate").isNull());
 }
 @Test void teacherTrendsKeepTheSameAuthorizedStudentsAndDoNotGroupByDisplayName()throws Exception {
  var teachers=send(6,query("/teachers","COUNSELOR"),200);assertEquals(1,teachers.get("total").asInt());var row=teachers.get("items").get(0);assertEquals("account:2",row.get("teacher_key").asString());assertEquals(5,row.get("expected").asInt());
  var detail=send(6,query("","COUNSELOR").param("teacherKey","account:2"),200);assertEquals(5,detail.get("summary").get("expected").asInt());assertEquals(10,detail.get("trend").size());
  send(6,query("","COUNSELOR").param("teacherKey","account:3"),404);send(2,query("/teachers","TEACHER").param("teacherKey","account:3"),404);send(4,query("/teachers","STUDENT").param("studentId",other),404);send(9,query("","ADMIN").param("teacherKey","account:2"),404);send(6,query("","COUNSELOR").param("teacherKey","2 OR 1=1"),400);
  var ownSummary=send(4,query("","STUDENT"),200).get("summary");assertEquals(2,ownSummary.get("expected").asInt());assertEquals(1,ownSummary.get("absent").asInt());
 }
 @Test void currentSemesterDashboardKeepsCapturedScopeAndWeightsEachWeekByMarkedStudents()throws Exception {
  String termAnchor=UUID.randomUUID().toString(), previous=UUID.randomUUID().toString();
  teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(
      termAnchor,classA,2L,"合成学期起止","合成学期",LocalDate.of(2026,9,7),1,"08:30","10:05",List.of(1,15),"合成教室"),"合成甲班",List.of(own)));
  teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(
      previous,classA,2L,"合成旧学期课程","合成上个学期",LocalDate.of(2026,3,2),1,"08:30","10:05",List.of(1),"合成教室"),"合成甲班",List.of(own)));
  set(db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,previous),own,"ABSENT");

  String url="/api/teaching/analytics";
  var result=send(6,get(url).param("view","COUNSELOR").param("semester","CURRENT"),200);
  assertEquals("合成学期",result.get("semester").asText());
  assertEquals("2026-09-07",result.get("from").asText());
  assertEquals("2026-12-14",result.get("to").asText());
  assertEquals("WEEK",result.get("trendUnit").asText());
  assertEquals(6,result.get("summary").get("expected").asInt());
  assertEquals(1,result.get("summary").get("absent").asInt());
  assertEquals(0,result.get("trend").get(14).get("expected").asInt());
  var week=result.get("trend").get(8);
  assertEquals("2026-11-02",week.get("day").asText());
  assertEquals(4,week.get("marked").asInt());
  assertEquals(25.0,week.get("absence_rate").asDouble());
  assertTrue(result.get("trend").get(0).get("absence_rate").isNull());
  assertEquals(1,send(6,get(url).param("view","COUNSELOR").param("semester","PREVIOUS"),200)
      .get("summary").get("absent").asInt());
  send(6,get(url).param("view","COUNSELOR").param("semester","CURRENT").param("classId",classB),404);
 }
 @Test void roleMatrixUsesCapturedClassesAndOwnIdentityInsteadOfCurrentAffiliation()throws Exception {
  for(long actor:List.of(6L,7L)){String view=actor==6?"COUNSELOR":"SECRETARY";var s=send(actor,query("",view),200).get("summary");assertEquals(5,s.get("expected").asInt());assertEquals(1,s.get("absent").asInt());assertEquals(25.0,s.get("absence_rate").asDouble());send(actor,query("",view).param("classId",classB),404);var people=send(actor,query("/students",view),200);assertEquals(3,people.get("total").asInt());assertTrue(people.toString().contains("合成转班"));}
  var ownRows=send(4,query("/students","STUDENT"),200);assertEquals(1,ownRows.get("total").asInt());assertEquals(own,ownRows.get("items").get(0).get("student_id").asString());assertEquals(50.0,ownRows.get("items").get(0).get("absence_rate").asDouble());send(4,query("/students","STUDENT").param("studentId",other),404);
  assertEquals(6,send(2,query("","TEACHER"),200).get("summary").get("expected").asInt());send(3,query("/students","TEACHER").param("lessonId",lesson),404);send(4,query("","ADMIN"),403);send(8,query("","TEACHER"),403);send(9,query("","ADMIN").param("classId",classA),404);
  mvc.perform(query("","ADMIN")).andExpect(status().isUnauthorized());
 }
 @Test void invalidCountsAndUnscopedInputFailClosedRatherThanReturningFakeZero()throws Exception {
  send(1,query("","ADMIN").with(r->{r.setParameter("to","2026-12-31");return r;}),400);send(1,query("/lessons","ADMIN").param("page","10000"),400);send(1,query("","ADMIN").param("classId","invalid"),400);
  set(lesson,own,"#N/A");send(1,query("","ADMIN"),503);set(lesson,own,"ON_TIME");db.update("DELETE FROM teaching_attendance_scopes WHERE lesson_id=? AND student_id=?",lesson,own);send(1,query("","ADMIN"),503);
 }
 @Test void duringClassEditsRetainAuditAndVersionGuardsAndRemainVisibleToTheStudent()throws Exception {
  var before=teaching.detail(2,"TEACHER",lesson);int revision=before.lesson().revision();
  send(2,put("/api/teaching/lessons/"+lesson+"/attendance").contentType("application/json").content(json.writeValueAsString(new TeachingService.RollCall(revision,List.of(new TeachingService.Mark(own,"ABSENT")),"",false))),400);
  var correction=new TeachingService.RollCall(revision,List.of(new TeachingService.Mark(own,"ABSENT")),"课堂内更正",false);send(2,put("/api/teaching/lessons/"+lesson+"/attendance").contentType("application/json").content(json.writeValueAsString(correction)),200);send(2,put("/api/teaching/lessons/"+lesson+"/attendance").contentType("application/json").content(json.writeValueAsString(correction)),409);
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));var audit=db.queryForMap("SELECT * FROM teaching_attendance_audit");assertEquals(2,((Number)audit.get("actor_id")).intValue());assertEquals("ON_TIME",audit.get("old_status"));assertEquals("ABSENT",audit.get("new_status"));assertEquals("课堂内更正",audit.get("reason"));
  assertEquals(2,send(4,query("","STUDENT"),200).get("summary").get("absent").asInt());
  String requestId=UUID.randomUUID().toString();var admin=new TeachingAdminCorrectionService.Correction(own,revision+1,"ABSENT","LATE","合成管理员更正",requestId);
  for(int i=0;i<2;i++)mvc.perform(post("/api/admin/teaching/lessons/"+lesson+"/correction").header("Authorization","Bearer "+tokens.get(1L)).contentType("application/json").content(json.writeValueAsString(admin))).andExpect(status().isNoContent());
  assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));assertEquals(1,db.queryForObject("SELECT actor_id FROM teaching_attendance_audit WHERE id=?",Integer.class,requestId));
  var futureMark=new TeachingService.RollCall(0,List.of(new TeachingService.Mark(own,"ABSENT")),"未来不写事实",false);send(2,put("/api/teaching/lessons/"+future+"/attendance").contentType("application/json").content(json.writeValueAsString(futureMark)),409);
 }
 @Test void largerRosterKeepsAggregatesCorrectAndResponsesPaged()throws Exception {
  List<Object[]> batch=new ArrayList<>();List<String> ids=new ArrayList<>();for(int i=0;i<1000;i++){String id=UUID.randomUUID().toString();ids.add(id);batch.add(new Object[]{id,1,classA,"LOAD-"+String.format("%04d",i),"合成容量学生"+i});}
  db.batchUpdate("INSERT INTO teaching_students(id,school_id,class_id,student_number,name) VALUES(?,?,?,?,?)",batch);
  teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(UUID.randomUUID().toString(),classA,2L,"合成容量课程","合成学期",LocalDate.of(2026,9,7),1,"08:30","10:05",List.of(1,2,3,4,5,6,7,8,9,10,11,12),"合成教室"),"合成容量班",ids));
  long start=System.nanoTime();var body=send(1,query("","ADMIN").with(r->{r.setParameter("from","2026-10-05");r.setParameter("to","2026-11-04");return r;}),200);assertEquals(5006,body.get("summary").get("expected").asInt());assertEquals(5,body.get("summary").get("marked").asInt());
  var people=send(1,query("/students","ADMIN").with(r->{r.setParameter("from","2026-10-05");r.setParameter("to","2026-11-04");return r;}),200);assertEquals(1004,people.get("total").asInt());assertEquals(50,people.get("items").size());assertTrue((System.nanoTime()-start)/1_000_000<5000,"Bounded aggregate reads exceeded local test budget");
 }
 @Test void classStartAndEndBoundariesFollowExistingCorrectionRules()throws Exception {
  now.set(Instant.parse("2026-11-04T00:29:59Z"));send(2,put("/api/teaching/lessons/"+lesson+"/attendance").contentType("application/json").content(json.writeValueAsString(new TeachingService.RollCall(0,List.of(new TeachingService.Mark(unregistered,"ABSENT")),"",false))),400);
  now.set(Instant.parse("2026-11-04T00:30:00Z"));send(2,put("/api/teaching/lessons/"+lesson+"/attendance").contentType("application/json").content(json.writeValueAsString(new TeachingService.RollCall(0,List.of(new TeachingService.Mark(unregistered,"ABSENT")),"",false))),200);
  now.set(Instant.parse("2026-11-04T02:05:00Z"));send(2,put("/api/teaching/lessons/"+lesson+"/attendance").contentType("application/json").content(json.writeValueAsString(new TeachingService.RollCall(1,List.of(new TeachingService.Mark(unregistered,"ON_TIME")),"下课时更正",false))),409);
  now.set(Instant.parse("2026-11-04T02:05:01Z"));send(2,put("/api/teaching/lessons/"+lesson+"/attendance").contentType("application/json").content(json.writeValueAsString(new TeachingService.RollCall(1,List.of(new TeachingService.Mark(unregistered,"ABSENT")),"",false))),409);
 }
 @Test void teacherDayUsesBeijingMidnightAndDoesNotAcceptClientDateOrAnotherIdentity()throws Exception {
  now.set(Instant.parse("2026-11-03T16:00:00Z"));
  var result=send(2,get("/api/teaching/teacher-day").param("from","2026-11-11").param("to","2026-11-11").param("view","ADMIN").param("teacherId","3"),200);
  assertEquals("2026-11-04",result.get("date").asString());assertEquals(1,result.get("page").get("today").asInt());assertEquals(1,result.get("page").get("total").asInt());assertEquals(lesson,result.get("page").get("items").get(0).get("id").asString());
  assertEquals(4,result.get("page").get("items").get(0).get("counts").properties().stream().mapToInt(e->e.getValue().asInt()).sum());
  now.set(Instant.parse("2026-11-04T15:59:59Z"));assertEquals(1,send(2,get("/api/teaching/teacher-day"),200).get("page").get("total").asInt());
  now.set(Instant.parse("2026-11-04T16:00:00Z"));result=send(2,get("/api/teaching/teacher-day"),200);assertEquals("2026-11-05",result.get("date").asString());assertEquals(0,result.get("page").get("total").asInt());
  for(long actor:List.of(1L,4L,6L,7L,8L,9L))send(actor,get("/api/teaching/teacher-day"),403);
  mvc.perform(get("/api/teaching/teacher-day")).andExpect(status().isUnauthorized());
 }
 @Test void teacherFutureAndHistoryReadsRetainAssignmentsAndNeverGrantEarlyOrCrossTeacherWrites()throws Exception {
  String pages="/api/teaching/lessons/page",detail="/api/teaching/lessons/";
  var upcoming=send(2,get(pages).param("view","TEACHER").param("from","2026-11-05").param("to","2026-12-05").param("teacherId","3"),200);
  assertEquals(1,upcoming.get("total").asInt());assertEquals(future,upcoming.get("items").get(0).get("id").asString());assertEquals(0,upcoming.get("summary").get("counts").get("absent").asInt());
  var history=send(2,get(pages).param("view","TEACHER").param("from","2026-10-05").param("to","2026-11-03"),200);
  assertEquals(1,history.get("total").asInt());assertEquals(past,history.get("items").get(0).get("id").asString());assertEquals(1,history.get("summary").get("counts").get("absent").asInt());
  assertEquals(2,send(2,get(detail+past+"/page").param("view","TEACHER"),200).get("detail").get("entries").size());
  var next=send(2,get(detail+future+"/page").param("view","TEACHER"),200).get("detail");assertFalse(next.get("canMark").asBoolean());
  assertTrue(teaching.access(3).views().contains("TEACHER"));
  send(3,get(detail+future+"/page").param("view","TEACHER"),404);
  assertFalse(teaching.access(9).views().contains("TEACHER"));
  send(9,get(detail+future+"/page").param("view","TEACHER"),403);
  for(long actor:List.of(4L,6L,7L,8L))send(actor,get(pages).param("view","TEACHER").param("from","2026-11-05").param("to","2026-12-05"),403);
  mvc.perform(get(pages).param("view","TEACHER").param("from","2026-11-05").param("to","2026-12-05")).andExpect(status().isUnauthorized());
  var mark=new TeachingService.RollCall(0,List.of(new TeachingService.Mark(unregistered,"ON_TIME")),"",false);
  send(2,put(detail+future+"/attendance").contentType("application/json").content(json.writeValueAsString(mark)),409);
  now.set(Instant.parse("2026-11-11T00:24:59Z"));assertFalse(send(2,get(detail+future+"/page").param("view","TEACHER"),200).get("detail").get("canMark").asBoolean());
  now.set(Instant.parse("2026-11-11T00:25:00Z"));next=send(2,get(detail+future+"/page").param("view","TEACHER"),200).get("detail");assertTrue(next.get("canMark").asBoolean());assertFalse(next.get("canRecordAbsence").asBoolean());
  send(2,put(detail+future+"/attendance").contentType("application/json").content(json.writeValueAsString(mark)),200);
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND actor_id=2",Integer.class,future));
  var ownHistory=send(4,get(detail+future+"/page").param("view","STUDENT"),200).get("detail");assertEquals(1,ownHistory.get("entries").size());assertEquals(own,ownHistory.get("entries").get(0).get("studentId").asString());
 }
 @Test void tenMinuteRemindersAreIdempotentAndLegacyFiveMinuteNoticesRemainReadableWithoutMigration()throws Exception {
  now.set(Instant.parse("2026-11-04T00:19:59Z"));assertEquals(0,send(2,get("/api/teaching/teacher-day"),200).get("reminders").size());teaching.dispatchDueNotices();assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_notices WHERE user_id=2 AND lesson_id=?",Integer.class,lesson));
  now.set(Instant.parse("2026-11-04T00:20:00Z"));var result=send(2,get("/api/teaching/teacher-day"),200);assertEquals(1,result.get("reminders").size());assertEquals(lesson,result.get("reminders").get(0).get("id").asString());
  teaching.dispatchDueNotices();teaching.dispatchDueNotices();assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_notices WHERE user_id=2 AND lesson_id=?",Integer.class,lesson));
  db.update("UPDATE teaching_notices SET due_at=? WHERE user_id=2 AND lesson_id=?",java.sql.Timestamp.from(Instant.parse("2026-11-04T00:25:00Z")),lesson);
  var notices=teaching.notices(2);assertEquals(1,notices.size());assertEquals(Instant.parse("2026-11-04T00:20:00Z"),notices.get(0).dueAt());
  now.set(Instant.parse("2026-11-04T00:29:59Z"));assertEquals(1,teaching.teacherDay(2,0,50,"").reminders().size());now.set(Instant.parse("2026-11-04T00:30:00Z"));assertTrue(teaching.teacherDay(2,0,50,"").reminders().isEmpty());
  now.set(Instant.parse("2026-11-04T00:20:00Z"));db.update("UPDATE teaching_lessons SET cancelled=TRUE WHERE id=?",lesson);assertTrue(teaching.teacherDay(2,0,50,"").reminders().isEmpty());assertTrue(teaching.notices(2).isEmpty());
  db.update("UPDATE teaching_lessons SET cancelled=FALSE,finalized=TRUE WHERE id=?",lesson);assertTrue(teaching.teacherDay(2,0,50,"").reminders().isEmpty());db.update("UPDATE teaching_lessons SET finalized=FALSE WHERE id=?",lesson);
  db.update("UPDATE teaching_courses SET teacher_id=3 WHERE id=?",course);assertEquals(0,teaching.teacherDay(2,0,50,"").page().total());assertTrue(teaching.notices(2).isEmpty());assertEquals(1,teaching.teacherDay(3,0,50,"").reminders().size());
 }
 @Test void personalSearchUsesAuthorizedHistoricalScopeAndEscapesWildcards()throws Exception {
  var results=send(6,query("/students","COUNSELOR").param("search","未注册"),200);assertEquals(1,results.get("total").asInt());assertEquals(unregistered,results.get("items").get(0).get("student_id").asString());
  assertEquals(1,send(6,query("/students","COUNSELOR").param("search","a-2"),200).get("total").asInt());
  assertEquals(0,send(6,query("/students","COUNSELOR").param("search","B-1"),200).get("total").asInt());assertEquals(0,send(4,query("/students","STUDENT").param("search","B-1"),200).get("total").asInt());
  for(String text:List.of("%","_","!","' OR 1=1"))assertEquals(0,send(6,query("/students","COUNSELOR").param("search",text),200).get("total").asInt());
  send(6,query("/students","COUNSELOR").param("search","x".repeat(101)),400);send(6,query("/students","COUNSELOR").param("classId",classB).param("search","B-1"),404);
 }

}
