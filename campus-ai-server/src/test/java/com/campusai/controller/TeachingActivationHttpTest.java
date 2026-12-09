package com.campusai.controller;

import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.security.*;
import com.campusai.teaching.*;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Synthetic identities only; the opt-in service is never connected to the application database. */
@Timeout(30)
class TeachingActivationHttpTest {
 @Configuration @EnableTransactionManagement(proxyTargetClass=true) static class Tx {}
 JdbcTemplate db;ObjectMapper json;MockMvc mvc;AnnotationConfigApplicationContext context;String mysqlSchema;
 TeachingActivationService activation;TeachingService teaching;TeachingIntakeService intake;TeachingIdentityService identities;
 BCryptPasswordEncoder passwords=new BCryptPasswordEncoder(4);Map<Long,String> tokens=new HashMap<>();LoginThrottle throttle;
 AtomicReference<Instant> now=new AtomicReference<>(Instant.parse("2026-11-04T01:20:00Z"));
 Clock clock=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now.get();}};
 String clazz=TeachingIntakeService.id(1,"class","2"),profile=TeachingIntakeService.id(1,"teacher-label","合成任课教师");
 List<String> courses=new ArrayList<>(),lessonsBefore;List<String> members;
 TeachingActivationService.Selection selection=new TeachingActivationService.Selection("hechenglaoshi",profile,List.of("ACT.01"));
 String adminRoot="/api/admin/teaching/teacher-activation",publicRoot="/api/auth/teacher-activation";

 @BeforeEach void setup()throws Exception {
  String url="jdbc:h2:mem:activation"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1",user="sa",password="";
  if("true".equals(System.getenv("ZHONGDE_MYSQL"))){String port=System.getenv("ZHONGDE_MYSQL_PORT");assertNotNull(port);assertTrue(port.matches("[0-9]{4,5}"));user=System.getenv("ZHONGDE_MYSQL_USER");password=System.getenv("ZHONGDE_MYSQL_PASSWORD");mysqlSchema="zhongde_activation_synthetic_"+UUID.randomUUID().toString().replace("-","");try(var c=java.sql.DriverManager.getConnection("jdbc:mysql://127.0.0.1:"+port+"/",user,password);var statement=c.createStatement()){statement.execute("CREATE DATABASE `"+mysqlSchema+"` CHARACTER SET utf8mb4");}url="jdbc:mysql://127.0.0.1:"+port+"/"+mysqlSchema+"?serverTimezone=Asia/Shanghai";}
  var ds=new DriverManagerDataSource(url,user,password);db=new JdbcTemplate(ds);json=new ObjectMapper();
  db.execute("CREATE TABLE users(id BIGINT AUTO_INCREMENT PRIMARY KEY,school_id BIGINT,role VARCHAR(16),status INT,nickname VARCHAR(100),username VARCHAR(100) UNIQUE,password_hash VARCHAR(255))");
  db.execute("CREATE TABLE user_privacy_consents(user_id BIGINT PRIMARY KEY,policy_version VARCHAR(32))");
  for(long id:List.of(1L,2L,3L,9L))db.update("INSERT INTO users VALUES(?,?,?,?,?,?,?)",id,id==9?2:1,id==1||id==9?"ADMIN":"STUDENT",1,"合成用户"+id,"activation"+id,passwords.encode("synthetic-old-password"));
  for(String file:List.of("2026-10-14-teaching-attendance.sql","2026-10-15-teaching-identities.sql","2026-10-15-teaching-rosters.sql","2026-11-03-zhongde-intake.sql","2026-11-03-zhongde-selection.sql","2026-11-03-zhongde-corrections.sql","2026-11-03-zhongde-source-checks.sql","2026-11-03-zhongde-source-catalog.sql","2026-10-17-teaching-responsibilities.sql","2026-11-04-teacher-activation.sql","2026-11-04-staff-activation-scopes.sql"))for(String sql:Files.readString(Path.of("../deploy/migrations/"+file)).split(";"))if(!sql.isBlank())db.execute(sql);
  context=new AnnotationConfigApplicationContext();context.register(Tx.class);context.registerBean(PlatformTransactionManager.class,()->new DataSourceTransactionManager(ds));
  context.registerBean(TeachingIdentityService.class,()->new TeachingIdentityService(db,true,clock));
  context.registerBean(TeachingService.class,()->new TeachingService(db,json,true,clock,context.getBean(TeachingIdentityService.class),100,1000,0,true));
  context.registerBean(TeachingIntakeService.class,()->new TeachingIntakeService(db,context.getBean(TeachingService.class),context.getBean(TeachingIdentityService.class),true));
  context.registerBean(TeachingSourceCatalog.class,()->new TeachingSourceCatalog(db));
  context.registerBean(TeachingResponsibilityService.class,()->new TeachingResponsibilityService(db,context.getBean(TeachingService.class),context.getBean(TeachingIdentityService.class),true,clock));
  context.registerBean(TeachingActivationService.class,()->new TeachingActivationService(db,json,passwords,context.getBean(TeachingIdentityService.class),context.getBean(TeachingIntakeService.class),true,clock));context.refresh();
  activation=context.getBean(TeachingActivationService.class);teaching=context.getBean(TeachingService.class);intake=context.getBean(TeachingIntakeService.class);identities=context.getBean(TeachingIdentityService.class);
  var role=identities.apply(2,new TeachingIdentityService.Apply("TEACHER",0));identities.review(1,role.id(),new TeachingIdentityService.Review(role.revision(),"APPROVE","合成审核依据"));
  var candidates=List.of(new TeachingIntakeService.Candidate("activation-one",2,"合成核验课程","ACT.01","合成任课教师",1,1,2,"1-2","合成教室"),new TeachingIntakeService.Candidate("activation-two",2,"合成核验课程","ACT.01","合成任课教师",3,1,2,"1-2","合成教室"));
  intake.ingest(1,new TeachingIntakeService.Intake(List.of(new TeachingIntakeService.Student("ACT-1","合成甲",2,"active"),new TeachingIntakeService.Student("ACT-2","合成乙",2,"active"),new TeachingIntakeService.Student("ACT-12","合成转出",2,"transfer_out")),candidates));
  members=db.queryForList("SELECT student_id FROM teaching_intake_memberships WHERE class_id=? AND status='active' ORDER BY student_id",String.class,clazz);
  for(var candidate:candidates){String id=TeachingIntakeService.id(1,"candidate",candidate.key());String fields=json.writeValueAsString(List.of(2,candidate.course(),candidate.code(),candidate.teacherLabel(),candidate.weekday(),candidate.firstPeriod(),candidate.lastPeriod(),candidate.weeks(),candidate.room()));
   db.update("INSERT INTO teaching_intake_source_checks(candidate_id,school_id,source_sha256,fields_sha256,evidence_ref,checked_by) VALUES(?,1,?,?,?,?)",id,"a".repeat(64),sha(fields),"synthetic source check","SYNTHETIC");
   String course=UUID.randomUUID().toString();courses.add(course);teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,clazz,2L,candidate.course(),ZhongdeBellSchedule.TERM,ZhongdeBellSchedule.FIRST_MONDAY,candidate.weekday(),"08:30","10:05",List.of(1,2),candidate.room()),"合成二班",members));
   db.update("UPDATE teaching_courses SET teacher_id=NULL WHERE id=?",course);db.update("INSERT INTO teaching_source_publications(candidate_id,school_id,course_id,class_id,evidence_ref) VALUES(?,1,?,?,?)",id,course,clazz,"synthetic source publication");db.update("UPDATE teaching_intake_candidates SET published_course_id=? WHERE id=?",course,id);
  }
  context.getBean(TeachingSourceCatalog.class).reconcile(1);lessonsBefore=db.queryForList("SELECT id FROM teaching_lessons ORDER BY id",String.class);
  // A prior administrator mark must survive assigning a real identity later.
  String recorded=lessonsBefore.get(0);db.update("UPDATE teaching_attendance SET status='ON_TIME' WHERE lesson_id=? AND student_id=?",recorded,members.get(0));db.update("INSERT INTO teaching_attendance_audit VALUES(?,1,?,?,1,'UNKNOWN','ON_TIME','合成历史代点名',CURRENT_TIMESTAMP)",UUID.randomUUID().toString(),recorded,members.get(0));
  byte[] key=new byte[64];new SecureRandom().nextBytes(key);var jwt=new JwtService(Base64.getEncoder().encodeToString(key),60000);var sessions=mock(AuthSessionService.class);
  for(long id:List.of(1L,2L,3L,9L)){User u=new User();u.setId(id);u.setSchoolId(id==9?2L:1L);u.setRole(id==1||id==9?"ADMIN":"STUDENT");u.setStatus(1);u.setUsername("activation"+id);tokens.put(id,jwt.generateToken(u,"activation-"+id));when(sessions.active("activation-"+id,id,u.getRole())).thenReturn(true);}
  throttle=mock(LoginThrottle.class);mvc=MockMvcBuilders.standaloneSetup(new TeachingActivationController(activation,json,throttle)).setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ApiBoundaryFilter("http://localhost:5173")).addMappedInterceptors(new String[]{"/api/admin/**"},new JwtInterceptor(jwt,sessions)).build();
 }
 @AfterEach void close()throws Exception {if(context!=null)context.close();if(mysqlSchema!=null){try(var c=db.getDataSource().getConnection();var statement=c.createStatement()){statement.execute("DROP DATABASE `"+mysqlSchema+"`");}}}
 static String sha(String value)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
 JsonNode send(Long actor,MockHttpServletRequestBuilder request,Object body,int status)throws Exception{request.header("Origin","http://localhost:5173");if(actor!=null)request.header("Authorization","Bearer "+tokens.get(actor));if(body!=null)request.contentType("application/json").content(json.writeValueAsString(body));var result=mvc.perform(request).andReturn();assertEquals(status,result.getResponse().getStatus(),()->String.valueOf(result.getResolvedException()));if(status!=401)assertTrue(result.getResponse().getHeader("Cache-Control").contains("no-store"));String text=result.getResponse().getContentAsString();return text.isBlank()?null:json.readTree(text);}
 String hash(){return (String)activation.preview(1,selection).get("scopeHash");}
 long provision(){return ((Number)activation.provision(1,new TeachingActivationService.Provision(selection,hash(),UUID.randomUUID().toString())).get("userId")).longValue();}
 String issue(long user,int revision){return (String)activation.issue(1,user,new TeachingActivationService.Issue(hash(),revision,true,"SYNTHETIC-IDENTITY-REVIEW")).get("code");}
 TeachingActivationService.Activation body(String code){return new TeachingActivationService.Activation(code,"synthetic-own-password",true,PrivacyPolicyVersion.CURRENT);}
 void failure(int code,Runnable call){assertEquals(code,assertThrows(ResponseStatusException.class,call::run).getStatusCode().value());}

 @Test void disabledProvisionIsIdempotentAndNeverResetsOrGrantsAnExistingAccount()throws Exception {
  var preview=send(1L,post(adminRoot+"/preview"),selection,200);assertTrue(preview.get("usernameAvailable").asBoolean());assertEquals(2,preview.get("students").asInt());assertEquals("合成核验课程",preview.path("courses").get(0).asText());assertEquals(4,preview.get("lessons").asInt());
  String request=UUID.randomUUID().toString(),scope=hash();var input=new TeachingActivationService.Provision(selection,scope,request);long user=((Number)activation.provision(1,input).get("userId")).longValue();assertEquals(user,((Number)activation.provision(1,input).get("userId")).longValue());
  assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertFalse(passwords.matches("synthetic-own-password",db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user)));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents",Integer.class));
  failure(409,()->activation.provision(1,new TeachingActivationService.Provision(new TeachingActivationService.Selection("hechenglaoshi",profile,List.of("DIFFERENT")),scope,request)));
  var occupied=new TeachingActivationService.Selection("activationtwo",profile,List.of("ACT.01"));db.update("UPDATE users SET username='activationtwo' WHERE id=2");String original=db.queryForObject("SELECT password_hash FROM users WHERE id=2",String.class);failure(409,()->activation.provision(1,new TeachingActivationService.Provision(occupied,(String)activation.preview(1,occupied).get("scopeHash"),UUID.randomUUID().toString())));assertEquals(original,db.queryForObject("SELECT password_hash FROM users WHERE id=2",String.class));
 }
 @Test void identityReviewIsIndependentAndRotationExpiryAndRevisionAreEnforced()throws Exception {
  long user=provision();failure(400,()->activation.issue(1,user,new TeachingActivationService.Issue(hash(),0,false,"name only")));String first=issue(user,0);assertEquals(43,first.length());assertEquals(sha(first),db.queryForObject("SELECT token_hash FROM teaching_teacher_activation_requests",String.class));assertFalse(activation.status(1,user).toString().contains(first));
  failure(409,()->issue(user,0));String second=issue(user,1);failure(400,()->activation.previewCode(first));assertEquals("hechenglaoshi",activation.previewCode(second).get("username"));now.set(now.get().atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate().plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant());failure(400,()->activation.activate(body(second)));assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));
 }
 @Test void explicitAdministratorConfirmationRetainsActualActorTargetTimeAndActionWithoutInventedExternalEvidence()throws Exception {
  long target=provision();String action="页面操作：管理员确认身份及授权范围";var input=new TeachingActivationService.Issue(hash(),0,true,action);
  send(null,post(adminRoot+"/"+target+"/issue"),input,401);send(2L,post(adminRoot+"/"+target+"/issue"),input,403);send(9L,post(adminRoot+"/"+target+"/issue"),input,404);
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests",Integer.class));send(1L,post(adminRoot+"/"+target+"/issue"),input,200);
  assertEquals(1,db.queryForObject("SELECT reviewed_by FROM teaching_teacher_activation_requests WHERE user_id=?",Integer.class,target));assertEquals(action,db.queryForObject("SELECT identity_evidence FROM teaching_teacher_activation_requests WHERE user_id=?",String.class,target));assertEquals(now.get(),db.queryForObject("SELECT reviewed_at FROM teaching_teacher_activation_requests WHERE user_id=?",java.sql.Timestamp.class,target).toInstant());
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE user_id=? AND actor_id=1 AND action='IDENTITY_REVIEW_ISSUE' AND evidence_ref=?",Integer.class,target,action));assertEquals(now.get(),db.queryForObject("SELECT recorded_at FROM teaching_teacher_activation_audit WHERE user_id=? AND action='IDENTITY_REVIEW_ISSUE'",java.sql.Timestamp.class,target).toInstant());
  send(1L,post(adminRoot+"/"+target+"/issue"),input,409);assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE user_id=? AND action='IDENTITY_REVIEW_ISSUE'",Integer.class,target));assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,target));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,target));
 }
 @Test void successfulSelfActivationAttachesOnlyReviewedCoursesWithoutRebuildingHistory()throws Exception {
  long user=provision();String code=issue(user,0);var preview=send(null,post(publicRoot+"/preview"),Map.of("code",code),200);assertEquals(Set.of("username","expiresAt","policyVersion","teachingRole"),json.convertValue(preview,Map.class).keySet());
  send(null,post(publicRoot+"/activate"),body(code),204);assertEquals(1,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertTrue(passwords.matches("synthetic-own-password",db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user)));assertEquals("STUDENT",db.queryForObject("SELECT role FROM users WHERE id=?",String.class,user));assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));assertTrue(teaching.access(user).views().contains("TEACHER"));
  assertEquals(lessonsBefore,db.queryForList("SELECT id FROM teaching_lessons ORDER BY id",String.class));assertEquals(8,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance WHERE status='ON_TIME'",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE actor_id=1",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents WHERE user_id=?",Integer.class,user));assertEquals(1,db.queryForObject("SELECT actor_id FROM teaching_identity_audit WHERE new_status='APPROVED' AND application_id=(SELECT id FROM teaching_identities WHERE user_id=?)",Integer.class,user));assertEquals(user,db.queryForObject("SELECT actor_id FROM teaching_teacher_activation_audit WHERE action='SELF_ACTIVATION'",Long.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=?",Integer.class,user));
  String old=db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user);send(null,post(publicRoot+"/activate"),body(code),400);assertEquals(old,db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user));verify(throttle,atLeastOnce()).checkRecovery(startsWith("teacher-activation:"),any());
 }
 @Test void activationRequiresAllClassesOfACombinedOfferingAndRetainsItsOriginalLessons() throws Exception {
  String firstClass = TeachingIntakeService.id(1, "class", "1");
  var sibling = new TeachingIntakeService.Candidate("activation-sibling", 1, "合成核验课程", "ACT.01",
      "合成任课教师", 1, 1, 2, "1-2", "合成教室");
  intake.ingest(1, new TeachingIntakeService.Intake(
      List.of(new TeachingIntakeService.Student("ACT-3", "合成一班学生", 1, "active")), List.of(sibling)));
  String candidate = TeachingIntakeService.id(1, "candidate", sibling.key());
  String fields = json.writeValueAsString(List.of(1, sibling.course(), sibling.code(), sibling.teacherLabel(),
      sibling.weekday(), sibling.firstPeriod(), sibling.lastPeriod(), sibling.weeks(), sibling.room()));
  db.update("INSERT INTO teaching_intake_source_checks VALUES(?,1,?,?,?, ?,CURRENT_TIMESTAMP)",
      candidate, "b".repeat(64), sha(fields), "synthetic source check", "SYNTHETIC");
  context.getBean(TeachingSourceCatalog.class).reconcile(1);
  String sharedCourse = courses.get(0);
  db.update("UPDATE teaching_intake_candidates SET published_course_id=? WHERE id=?", sharedCourse, candidate);
  String member = db.queryForObject("SELECT id FROM teaching_students WHERE class_id=?", String.class, firstClass);
  db.update("INSERT INTO teaching_course_members (course_id,student_id,school_id) VALUES(?,?,1)", sharedCourse, member);
  for (String lesson : db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=?", String.class, sharedCourse)) {
   db.update("INSERT INTO teaching_attendance (lesson_id,student_id,student_number,student_name) VALUES(?,?,?,?)",
       lesson, member, "ACT-3", "合成一班学生");
   db.update("INSERT INTO teaching_attendance_scopes (lesson_id,student_id,school_id,admin_class_id,college,source) "
       + "VALUES(?,?,1,?,'中德','CAPTURED_AT_CREATION')", lesson, member, firstClass);
  }
  var partial = new TeachingActivationService.Selection(selection.username(), profile, List.of("ACT.01"),
      "TEACHER", List.of(clazz));
  send(1L, post(adminRoot + "/preview"), partial, 409);
  var full = new TeachingActivationService.Selection(selection.username(), profile, List.of("ACT.01"),
      "TEACHER", List.of(firstClass, clazz));
  var preview = send(1L, post(adminRoot + "/preview"), full, 200);
  assertEquals(3, preview.path("students").asInt());
  assertEquals(4, preview.path("lessons").asInt());
  String scope = preview.path("scopeHash").asText();
  long user = send(1L, post(adminRoot + "/provision"),
      new TeachingActivationService.Provision(full, scope, UUID.randomUUID().toString()), 200).path("userId").asLong();
  String code = (String)activation.issue(1, user,
      new TeachingActivationService.Issue(scope, 0, true, "合成合班核验")).get("code");
  send(null, post(publicRoot + "/activate"), body(code), 204);
  assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?", Integer.class, user));
  assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM teaching_intake_reviews WHERE teacher_id=?", Integer.class, user));
  assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance WHERE status='ON_TIME'", Integer.class));
  assertEquals(lessonsBefore, db.queryForList("SELECT id FROM teaching_lessons ORDER BY id", String.class));
 }
 @Test void activationKeepsSourceCorrectionsOutOfTheTeacherRosterWithoutDiscardingAttendance() throws Exception {
  String excludedClass = TeachingIntakeService.id(1, "class", "1");
  var review = new TeachingIntakeService.Candidate("activation-review", 2, "合成核验课程", "ACT.01",
      "合成任课教师", 4, 1, 2, "1-2", "合成教室");
  intake.ingest(1, new TeachingIntakeService.Intake(
      List.of(new TeachingIntakeService.Student("ACT-3", "合成误入学生", 1, "active")), List.of(review)));
  String reviewId = TeachingIntakeService.id(1, "candidate", review.key());
  failure(409, () -> activation.preview(1, selection));
  db.update("UPDATE teaching_intake_candidates SET status='SOURCE_REVIEW' WHERE id=?", reviewId);

  String course = courses.get(0);
  String lesson = db.queryForObject("SELECT MIN(id) FROM teaching_lessons WHERE course_id=?", String.class, course);
  String excluded = db.queryForObject("SELECT id FROM teaching_students WHERE class_id=?", String.class, excludedClass);
  db.update("INSERT INTO teaching_course_members (course_id,student_id,school_id,active) VALUES(?,?,1,FALSE)",
      course, excluded);
  db.update("INSERT INTO teaching_attendance (lesson_id,student_id,student_number,student_name) VALUES(?,?,?,?)",
      lesson, excluded, "ACT-3", "合成误入学生");
  db.update("INSERT INTO teaching_attendance_scopes (lesson_id,student_id,school_id,admin_class_id,college,source) "
      + "VALUES(?,?,1,?,'中德','SOURCE_CORRECTION')", lesson, excluded, excludedClass);
  failure(409, () -> activation.preview(1, selection));
  db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?", lesson, excluded);
  db.update("UPDATE teaching_attendance SET status='ON_TIME' WHERE lesson_id=? AND student_id=?", lesson, excluded);
  failure(409, () -> activation.preview(1, selection));
  db.update("UPDATE teaching_attendance SET status='UNKNOWN' WHERE lesson_id=? AND student_id=?", lesson, excluded);
  String auditId = UUID.randomUUID().toString();
  db.update("INSERT INTO teaching_attendance_audit VALUES(?,1,?,?,1,'ON_TIME','UNKNOWN','合成纠错',CURRENT_TIMESTAMP)",
      auditId, lesson, excluded);
  failure(409, () -> activation.preview(1, selection));
  db.update("DELETE FROM teaching_attendance_audit WHERE id=?", auditId);

  long user = provision();
  String code = issue(user, 0);
  send(null, post(publicRoot + "/activate"), body(code), 204);
  assertEquals(new HashSet<>(members), teaching.detail(user, "TEACHER", lesson).entries().stream()
      .map(TeachingService.Entry::studentId).collect(java.util.stream.Collectors.toSet()));
  assertEquals(lessonsBefore, db.queryForList("SELECT id FROM teaching_lessons ORDER BY id", String.class));
  assertEquals("SOURCE_REVIEW", db.queryForObject(
      "SELECT status FROM teaching_intake_candidates WHERE id=? AND published_course_id IS NULL", String.class, reviewId));
  assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM teaching_attendance a "
      + "JOIN teaching_attendance_scopes r ON r.lesson_id=a.lesson_id AND r.student_id=a.student_id "
      + "WHERE a.lesson_id=? AND a.student_id=? AND a.status='UNKNOWN' AND r.withdrawn=TRUE", Integer.class, lesson, excluded));
 }
 @Test void publicRequestsCannotSelectRolesCoursesOrUsePublicNamesAsCredentials()throws Exception {
  send(null,post(adminRoot+"/preview"),selection,401);send(2L,post(adminRoot+"/preview"),selection,403);send(9L,post(adminRoot+"/preview"),selection,404);send(null,post(publicRoot+"/activate"),Map.of("username","hechenglaoshi","name","合成任课教师","password","synthetic-password"),400);
  long user=provision();String code=issue(user,0);send(null,post(publicRoot+"/activate"),Map.of("code",code,"password","synthetic-password","privacyAccepted",true,"policyVersion",PrivacyPolicyVersion.CURRENT,"teacherId",2),400);send(null,post(publicRoot+"/activate"),new TeachingActivationService.Activation(code,"short",true,PrivacyPolicyVersion.CURRENT),400);send(null,post(publicRoot+"/activate"),new TeachingActivationService.Activation(code,"synthetic-password",false,PrivacyPolicyVersion.CURRENT),400);assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));
 }
 @Test void changedSourceOrReviewerRevocationFailsBeforeAnyAccessIsGranted()throws Exception {
  long user=provision();String code=issue(user,0);db.update("UPDATE teaching_courses SET room='合成已更改教室' WHERE id=?",courses.get(0));send(null,post(publicRoot+"/activate"),body(code),409);assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_verified_staff",Integer.class));db.update("UPDATE teaching_courses SET room='合成教室' WHERE id=?",courses.get(0));db.update("UPDATE users SET status=0 WHERE id=1");send(null,post(publicRoot+"/preview"),Map.of("code",code),400);
 }
 @Test void latePublicationConflictRollsBackPasswordIdentityAndEveryCourseAssignment()throws Exception {
  long user=provision();String code=issue(user,0);teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(UUID.randomUUID().toString(),clazz,2L,"合成另一个冲突课程",ZhongdeBellSchedule.TERM,ZhongdeBellSchedule.FIRST_MONDAY,1,"08:30","10:05",List.of(1,2),"合成教室"),"合成二班",members));
  send(null,post(publicRoot+"/activate"),body(code),409);assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_verified_staff WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests WHERE consumed_at IS NOT NULL",Integer.class));
 }
 @Test void verifiedCoLocatedTeachingCodeBindsSeparateRostersWithoutChangingRollCallHistory()throws Exception {
  String classOne=TeachingIntakeService.id(1,"class","1");
  var shared=new TeachingIntakeService.Candidate("activation-co-located",1,"合成核验课程","ACT.01","合成任课教师",1,1,4,"1-2","合成教室");
  intake.ingest(1,new TeachingIntakeService.Intake(List.of(new TeachingIntakeService.Student("ACT-JOINT","合成另一班学生",1,"active")),List.of(shared)));
  String candidate=TeachingIntakeService.id(1,"candidate",shared.key());
  String fields=json.writeValueAsString(List.of(1,shared.course(),shared.code(),shared.teacherLabel(),1,1,4,shared.weeks(),shared.room()));
  db.update("INSERT INTO teaching_intake_source_checks(candidate_id,school_id,source_sha256,fields_sha256,evidence_ref,checked_by) VALUES(?,1,?,?,?,?)",
      candidate,"b".repeat(64),sha(fields),"synthetic same teaching code","SYNTHETIC");
  String other=UUID.randomUUID().toString();
  var otherMembers=db.queryForList("SELECT student_id FROM teaching_intake_memberships WHERE class_id=? AND status='active'",String.class,classOne);
  teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(
      other,classOne,2L,shared.course(),ZhongdeBellSchedule.TERM,ZhongdeBellSchedule.FIRST_MONDAY,1,"08:30","11:55",List.of(1,2),shared.room()),"合成一班",otherMembers));
  db.update("UPDATE teaching_courses SET teacher_id=NULL WHERE id=?",other);
  db.update("INSERT INTO teaching_source_publications(candidate_id,school_id,course_id,class_id,evidence_ref) VALUES(?,1,?,?,?)",candidate,other,classOne,"synthetic published source");
  db.update("UPDATE teaching_intake_candidates SET published_course_id=? WHERE id=?",other,candidate);
  context.getBean(TeachingSourceCatalog.class).reconcile(1);
  selection=new TeachingActivationService.Selection("hechenglaoshi",profile,List.of("ACT.01"),"TEACHER",List.of(clazz,classOne));
  var ids=db.queryForList("SELECT id FROM teaching_lessons ORDER BY id",String.class);
  long user=provision();
  send(null,post(publicRoot+"/activate"),body(issue(user,0)),204);
  assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));
  assertEquals(ids,db.queryForList("SELECT id FROM teaching_lessons ORDER BY id",String.class));
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
 }
 @Test void outsidePilotSnapshotsAndDisabledFeatureFailClosedWithoutWrites(){
  var off=new TeachingActivationService(db,json,passwords,identities,intake,false,clock);failure(503,()->off.previewCode("a".repeat(43)));failure(503,()->off.provision(1,new TeachingActivationService.Provision(selection,"unused",UUID.randomUUID().toString())));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts",Integer.class));
  String other=UUID.randomUUID().toString();teaching.createClass(1,new TeachingService.ClassInput(other,"synthetic college","synthetic other class",List.of(new TeachingService.Member("OTHER","synthetic other",null))));db.update("UPDATE teaching_attendance_scopes SET admin_class_id=? WHERE lesson_id=?",other,lessonsBefore.get(0));failure(409,()->activation.preview(1,selection));
 }
 @Test void concurrentActivationConsumesTheCodeOnceAndDoesNotDuplicateIdentityOrAudit()throws Exception {
  long user=provision();String code=issue(user,0);var executor=java.util.concurrent.Executors.newFixedThreadPool(2);var gate=new java.util.concurrent.CountDownLatch(1);
  try{java.util.concurrent.Callable<Integer> attempt=()->{gate.await();try{activation.activate(body(code));return 204;}catch(ResponseStatusException failure){return failure.getStatusCode().value();}};var first=executor.submit(attempt);var second=executor.submit(attempt);gate.countDown();var outcomes=new ArrayList<>(List.of(first.get(10,java.util.concurrent.TimeUnit.SECONDS),second.get(10,java.util.concurrent.TimeUnit.SECONDS)));Collections.sort(outcomes);assertEquals(List.of(204,400),outcomes);}finally{executor.shutdownNow();}
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE action='SELF_ACTIVATION'",Integer.class));assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));
 }
 TeachingActivationService.Selection counselorSelection(){
  String id=UUID.randomUUID().toString();db.update("INSERT INTO teaching_staff_candidates(id,school_id,label,kind) VALUES(?,1,'合成辅导员','COUNSELOR')",id);List<String> classes=new ArrayList<>();
  for(int n=1;n<=4;n++){String c=TeachingIntakeService.id(1,"class",String.valueOf(n));classes.add(c);if(db.queryForObject("SELECT COUNT(*) FROM teaching_classes WHERE id=?",Integer.class,c)==0)db.update("INSERT INTO teaching_classes VALUES(?,1,'合成学院',?,?)",c,"合成"+n+"班","s".repeat(64));db.update("INSERT INTO teaching_staff_candidate_scopes(candidate_id,school_id,class_id) VALUES(?,1,?)",id,c);}
  return new TeachingActivationService.Selection("hechengfudaoyuan",id,List.of(),"COUNSELOR",classes);
 }
 @Test void approvedOfflinePreparationWorksWhilePublicActivationRemainsClosedAndCreatesNoUsableAccess(){
  var off=new TeachingActivationService(db,json,passwords,identities,intake,false,clock);String fingerprint=(String)off.previewDisabled(1,selection).get("scopeHash");String request=UUID.randomUUID().toString();var input=new TeachingActivationService.Provision(selection,fingerprint,request);
  long user=((Number)off.provisionDisabled(1,input).get("userId")).longValue();assertEquals(user,((Number)off.provisionDisabled(1,input).get("userId")).longValue());assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents WHERE user_id=?",Integer.class,user));
  failure(503,()->off.issue(1,user,new TeachingActivationService.Issue(fingerprint,0,true,"SYNTHETIC REVIEW")));failure(503,()->off.provision(1,input));failure(403,()->off.previewDisabled(3,selection));failure(404,()->off.previewDisabled(9,selection));
 }
 @Test void oneSourceProfileCannotBeReservedAsMultipleAccountsAndCannotBeChangedToAnotherRole(){
  provision();var another=new TeachingActivationService.Selection("hechongzhanghao",profile,List.of("ACT.01"));failure(409,()->activation.provision(1,new TeachingActivationService.Provision(another,(String)activation.preview(1,another).get("scopeHash"),UUID.randomUUID().toString())));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts",Integer.class));
  failure(404,()->activation.preview(1,new TeachingActivationService.Selection("hechengshujiyuan",profile,List.of(),"SECRETARY",List.of(clazz))));failure(404,()->activation.preview(1,new TeachingActivationService.Selection("hechengfudaoyuan",profile,List.of(),"COUNSELOR",List.of(clazz))));
 }
 TeachingActivationService.SecretaryPlan secretaryPlan(){
  var classes=new ArrayList<String>();for(int n=1;n<=4;n++){String id=TeachingIntakeService.id(1,"class",String.valueOf(n));classes.add(id);if(db.queryForObject("SELECT COUNT(*) FROM teaching_classes WHERE id=?",Integer.class,id)==0)db.update("INSERT INTO teaching_classes VALUES(?,1,'合成学院',?,?)",id,"合成"+n+"班","s".repeat(64));}
  return new TeachingActivationService.SecretaryPlan("hechengshuji","合成书记",classes);
 }
 long secretaryProvision(TeachingActivationService.SecretaryPlan plan){String hash=(String)activation.previewSecretary(1,plan).get("scopeHash");return ((Number)activation.provisionSecretary(1,new TeachingActivationService.SecretaryProvision(plan,hash,UUID.randomUUID().toString())).get("userId")).longValue();}
 @Test void secretaryPreviewDoesNotCreateProfilesAndProvisionIsInactiveScopedAndIdempotent()throws Exception {
  var plan=secretaryPlan();int profiles=db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates",Integer.class);var preview=send(1L,post(adminRoot+"/secretary/preview"),plan,200);assertEquals("SECRETARY",preview.path("teachingRole").asText());assertEquals(4,preview.path("classIds").size());assertEquals(profiles,db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates",Integer.class));
  var input=new TeachingActivationService.SecretaryProvision(plan,preview.path("scopeHash").asText(),UUID.randomUUID().toString());long user=send(1L,post(adminRoot+"/secretary/provision"),input,200).path("userId").asLong();assertEquals(user,activation.provisionSecretary(1,input).get("userId"));
  assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE user_id=? AND actor_id=1 AND action='PROVISION_DISABLED'",Integer.class,user));
  var changed=new TeachingActivationService.SecretaryPlan(plan.username(),"另一合成人员",plan.classIds());failure(409,()->activation.provisionSecretary(1,new TeachingActivationService.SecretaryProvision(changed,input.scopeHash(),input.requestId())));assertEquals(plan.name(),db.queryForObject("SELECT nickname FROM users WHERE id=?",String.class,user));
 }
 @Test void secretaryPreparationRejectsNonAdminForeignDuplicateClassesAndExistingUsernameWithoutPartialWrites()throws Exception {
  var plan=secretaryPlan();String hash=(String)activation.previewSecretary(1,plan).get("scopeHash");int profiles=db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates",Integer.class);
  var input=new TeachingActivationService.SecretaryProvision(plan,hash,UUID.randomUUID().toString());send(null,post(adminRoot+"/secretary/provision"),input,401);send(3L,post(adminRoot+"/secretary/provision"),input,403);send(9L,post(adminRoot+"/secretary/provision"),input,404);
  failure(400,()->activation.previewSecretary(1,new TeachingActivationService.SecretaryPlan(plan.username(),plan.name(),List.of(clazz,clazz))));failure(400,()->activation.previewSecretary(1,new TeachingActivationService.SecretaryPlan(plan.username(),plan.name(),List.of("invalid"))));failure(409,()->activation.provisionSecretary(1,new TeachingActivationService.SecretaryProvision(plan,"0".repeat(64),input.requestId())));
  db.update("INSERT INTO users VALUES(77,1,'STUDENT',1,'合成既有用户',?,?)",plan.username(),passwords.encode("synthetic-existing"));failure(409,()->activation.provisionSecretary(1,input));assertTrue(passwords.matches("synthetic-existing",db.queryForObject("SELECT password_hash FROM users WHERE id=77",String.class)));assertEquals(profiles,db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts",Integer.class));
 }
 @Test void secretaryActivationGrantsOnlyExplicitClassesAndNoRollCallOrAdministrativePower()throws Exception {
  var plan=secretaryPlan();long user=secretaryProvision(plan);var pending=activation.accounts(1,0,25);var selected=json.valueToTree(pending.get("items")).get(0).path("selection");var choice=json.treeToValue(selected,TeachingActivationService.Selection.class);String hash=(String)activation.preview(1,choice).get("scopeHash");
  String code=(String)activation.issue(1,user,new TeachingActivationService.Issue(hash,0,true,"SYNTHETIC SECRETARY REVIEW")).get("code");assertEquals("SECRETARY",activation.previewCode(code).get("teachingRole"));assertTrue(Boolean.TRUE.equals(activation.temporaryLogin(plan.username(),code).get("requiresPasswordSetup")));activation.activate(body(code));failure(400,()->activation.activate(body(code)));
  assertEquals(Set.of("SECRETARY"),identities.approvedRoles(user));assertEquals(List.of("SECRETARY"),teaching.access(user).views());assertEquals("STUDENT",db.queryForObject("SELECT role FROM users WHERE id=?",String.class,user));assertEquals(4,teaching.classesForView(user,"SECRETARY").size());assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=? AND view_role='SECRETARY' AND scope_key LIKE 'CLASS:%'",Integer.class,user));assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_grant_audit WHERE user_id=? AND actor_id=1",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));
  String other=UUID.randomUUID().toString();db.update("INSERT INTO teaching_classes VALUES(?,1,'中德','合成第五班',?)",other,"x".repeat(64));failure(404,()->teaching.lessons(user,"SECRETARY",LocalDate.of(2026,11,4),LocalDate.of(2026,11,4),other));failure(403,()->teaching.lessons(user,"TEACHER",LocalDate.of(2026,11,4),LocalDate.of(2026,11,4)));failure(403,()->teaching.mark(user,lessonsBefore.get(0),new TeachingService.RollCall(0,List.of(),"",false)));failure(403,()->teaching.classes(user));
 }
 @Test void secretaryScopeChangeAndLateGrantFailureCannotPartiallyActivate()throws Exception {
  var plan=secretaryPlan();long user=secretaryProvision(plan);String profile=TeachingIntakeService.id(1,"secretary-account",plan.username());var choice=new TeachingActivationService.Selection(plan.username(),profile,List.of(),"SECRETARY",plan.classIds());String hash=(String)activation.preview(1,choice).get("scopeHash"),code=(String)activation.issue(1,user,new TeachingActivationService.Issue(hash,0,true,"SYNTHETIC REVIEW")).get("code");
  db.update("UPDATE teaching_staff_candidates SET label='合成变化姓名' WHERE id=?",profile);failure(409,()->activation.activate(body(code)));db.update("UPDATE teaching_staff_candidates SET label=? WHERE id=?",plan.name(),profile);
  String before=db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user),denied="CLASS:"+plan.classIds().stream().sorted().toList().get(1);db.execute("ALTER TABLE teaching_grant_audit ADD CONSTRAINT synthetic_secretary_failure CHECK(scope_key<>'"+denied+"')");assertThrows(org.springframework.dao.DataAccessException.class,()->activation.activate(body(code)));
  assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(before,db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grant_audit WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests WHERE consumed_at IS NOT NULL",Integer.class));
 }
 @Test void secretarySignedHttpSessionCanQueryAttendanceButCannotUseTeacherOrAdminOrLeaveReviewRoutes()throws Exception {
  long user=secretaryProvision(secretaryPlan());var pending=db.queryForMap("SELECT teacher_candidate_id,class_scope_json FROM teaching_pending_teacher_accounts WHERE user_id=?",user);var choice=new TeachingActivationService.Selection("hechengshuji",(String)pending.get("teacher_candidate_id"),List.of(),"SECRETARY",json.readValue((String)pending.get("class_scope_json"),new tools.jackson.core.type.TypeReference<List<String>>(){}));String hash=(String)activation.preview(1,choice).get("scopeHash"),code=(String)activation.issue(1,user,new TeachingActivationService.Issue(hash,0,true,"SYNTHETIC SECRETARY HTTP REVIEW")).get("code");activation.activate(body(code));
  byte[] key=new byte[64];new SecureRandom().nextBytes(key);var jwt=new JwtService(Base64.getEncoder().encodeToString(key),60000);var registry=mock(AuthSessionService.class);User principal=new User();principal.setId(user);principal.setSchoolId(1L);principal.setRole("STUDENT");principal.setStatus(1);principal.setUsername(choice.username());String auth="Bearer "+jwt.generateToken(principal,"synthetic-secretary-session");when(registry.active("synthetic-secretary-session",user,"STUDENT")).thenReturn(true);
  var scoped=MockMvcBuilders.standaloneSetup(new TeachingController(teaching,json,new TeacherAttendanceWrite(registry)),new TeachingAnalyticsController(new TeachingAnalyticsService(db,teaching,true),new AttendanceRegisterService(db,teaching,clock)),new AdminTeachingController(teaching,json),new AttendanceCorrectionController(new AttendanceCorrectionService(db,teaching,clock),teaching,json)).setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ApiBoundaryFilter("http://localhost:5173")).addInterceptors(new JwtInterceptor(jwt,registry)).build();
  scoped.perform(get("/api/teaching/analytics/options").param("view","SECRETARY").header("Authorization",auth)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.length()").value(4));
  String query="/api/teaching/analytics?view=SECRETARY&from=2026-09-07&to=2026-09-09";scoped.perform(get(query).header("Authorization",auth)).andExpect(status().isOk()).andExpect(jsonPath("$.summary.expected").value(4));scoped.perform(get(query)).andExpect(status().isUnauthorized());
  scoped.perform(get("/api/teaching/lessons/"+lessonsBefore.get(0)).param("view","SECRETARY").header("Authorization",auth)).andExpect(status().isOk()).andExpect(jsonPath("$.canMark").value(false));
  scoped.perform(put("/api/teaching/lessons/"+lessonsBefore.get(0)+"/attendance").header("Authorization",auth).contentType("application/json").content(json.writeValueAsString(new TeachingService.RollCall(0,List.of(),"合成拒绝写入",false)))).andExpect(status().isForbidden());
  scoped.perform(get("/api/admin/teaching/classes").header("Authorization",auth)).andExpect(status().isForbidden());scoped.perform(get("/api/teaching/analytics?view=TEACHER&from=2026-09-07&to=2026-09-09").header("Authorization",auth)).andExpect(status().isForbidden());
  scoped.perform(post("/api/teaching/lessons/"+lessonsBefore.get(0)+"/corrections/"+UUID.randomUUID()+"/review").header("Authorization",auth).contentType("application/json").content(json.writeValueAsString(new AttendanceCorrectionService.Review(0,true,"合成拒绝审批","SECRETARY")))).andExpect(status().isForbidden());
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit",Integer.class));
 }
 @Test void counselorSelfActivationUsesVersionedAuditedResponsibilityAndOnlyTheFourApprovedClasses()throws Exception {
  var choice=counselorSelection();String fingerprint=(String)activation.preview(1,choice).get("scopeHash");long user=((Number)activation.provision(1,new TeachingActivationService.Provision(choice,fingerprint,UUID.randomUUID().toString())).get("userId")).longValue();String code=(String)activation.issue(1,user,new TeachingActivationService.Issue(fingerprint,0,true,"SYNTHETIC COUNSELOR REVIEW")).get("code");
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=?",Integer.class,user));activation.activate(body(code));assertEquals(1,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=? AND view_role='COUNSELOR'",Integer.class,user));assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_grant_audit WHERE user_id=? AND actor_id=1",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));assertEquals(Set.of("COUNSELOR"),identities.approvedRoles(user));assertTrue(teaching.access(user).views().contains("COUNSELOR"));
  String other=UUID.randomUUID().toString();db.update("INSERT INTO teaching_classes VALUES(?,1,'合成外班学院','合成第五班',?)",other,"x".repeat(64));failure(404,()->teaching.lessons(user,"COUNSELOR",LocalDate.of(2026,11,4),LocalDate.of(2026,11,4),other));failure(403,()->teaching.mark(user,lessonsBefore.get(0),new TeachingService.RollCall(0,List.of(),"",false)));
 }
 @Test void counselorUnreviewedOrForeignClassNeverEntersThePendingScope(){
  var original=counselorSelection();String other=UUID.randomUUID().toString();db.update("INSERT INTO teaching_classes VALUES(?,1,'合成外班学院','合成第五班',?)",other,"x".repeat(64));var expanded=new ArrayList<>(original.classIds());expanded.add(other);failure(404,()->activation.preview(1,new TeachingActivationService.Selection(original.username(),original.teacherProfileId(),List.of(),"COUNSELOR",expanded)));failure(400,()->activation.preview(1,new TeachingActivationService.Selection(original.username(),original.teacherProfileId(),List.of("ACT.01"),"COUNSELOR",original.classIds())));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts",Integer.class));
 }
 @Test void lateCounselorGrantFailureRollsBackPasswordIdentityAndAllEarlierGrants()throws Exception {
  var choice=counselorSelection();String fingerprint=(String)activation.preview(1,choice).get("scopeHash");long user=((Number)activation.provision(1,new TeachingActivationService.Provision(choice,fingerprint,UUID.randomUUID().toString())).get("userId")).longValue();String before=db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user);String code=(String)activation.issue(1,user,new TeachingActivationService.Issue(fingerprint,0,true,"SYNTHETIC REVIEW")).get("code");
  String denied=choice.classIds().stream().sorted().toList().get(1);db.execute("ALTER TABLE teaching_grant_audit ADD CONSTRAINT synthetic_counselor_failure CHECK(scope_key<>'"+denied+"')");assertThrows(org.springframework.dao.DataAccessException.class,()->activation.activate(body(code)));
  assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(before,db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grant_audit WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests WHERE consumed_at IS NOT NULL",Integer.class));
 }

 @Test void administratorQueueIsBoundedScopedAndNeverReturnsAnActivationSecret()throws Exception {
  long user=provision();String code=issue(user,0);var result=send(1L,get(adminRoot),null,200);assertTrue(result.path("enabled").asBoolean());assertEquals(1,result.path("total").asInt());var item=result.path("items").get(0);assertEquals(user,item.path("userId").asLong());assertEquals("READY",item.path("state").asText());assertEquals("TEACHER",item.path("selection").path("teachingRole").asText());assertEquals(clazz,item.path("classes").get(0).path("id").asText());assertFalse(result.toString().contains(code));assertFalse(result.toString().contains("token_hash"));assertFalse(result.toString().contains("password_hash"));
  send(null,get(adminRoot),null,401);send(3L,get(adminRoot),null,403);assertEquals(0,send(9L,get(adminRoot),null,200).path("total").asInt());send(1L,get(adminRoot+"?page=-1"),null,400);send(1L,get(adminRoot+"?size=51"),null,400);
  var off=new TeachingActivationService(db,json,passwords,identities,intake,false,clock);assertEquals(false,off.accounts(1,0,25).get("enabled"));assertEquals(List.of(),off.accounts(1,0,25).get("items"));failure(403,()->off.accounts(3,0,25));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests",Integer.class));
 }
 @Test void revokeImmediatelyInvalidatesTheLinkAndRequiresFreshVersionBeforeReissue()throws Exception {
  long user=provision();String code=issue(user,0);String password=db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user);var revoked=send(1L,post(adminRoot+"/"+user+"/revoke"),new TeachingActivationService.Revoke(1,"SYNTHETIC administrator revoke"),200);assertEquals("REVOKED",revoked.path("state").asText());assertEquals(2,revoked.path("revision").asInt());assertEquals(clock.instant().toString(),revoked.path("serverNow").asText());failure(400,()->activation.previewCode(code));failure(400,()->activation.activate(body(code)));failure(409,()->issue(user,1));assertEquals(password,db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user));assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE action='REVOKE_LINK' AND actor_id=1 AND user_id=?",Integer.class,user));
  String fresh=issue(user,2);assertEquals("READY",activation.status(1,user).get("state"));assertNotEquals(code,fresh);failure(400,()->activation.activate(body(code)));activation.activate(body(fresh));assertEquals("ACTIVATED",activation.status(1,user).get("state"));failure(409,()->activation.revoke(1,user,new TeachingActivationService.Revoke(3,"SYNTHETIC too late")));assertTrue(passwords.matches("synthetic-own-password",db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,user)));
 }
 @Test void revocationRejectsOrdinaryForeignAnonymousAndStaleActorsWithoutChangingTheRequest()throws Exception {
  long user=provision();String code=issue(user,0);String endpoint=adminRoot+"/"+user+"/revoke";var body=new TeachingActivationService.Revoke(1,"SYNTHETIC revoke");send(null,post(endpoint),body,401);send(3L,post(endpoint),body,403);send(9L,post(endpoint),body,404);send(1L,post(endpoint),new TeachingActivationService.Revoke(1,""),400);send(1L,post(endpoint),new TeachingActivationService.Revoke(2,"SYNTHETIC stale"),409);assertEquals("READY",activation.status(1,user).get("state"));assertEquals("hechenglaoshi",activation.previewCode(code).get("username"));
 }
 @Test void concurrentRevokeAndSelfActivationHaveExactlyOneWinningTransition()throws Exception {
  long user=provision();String code=issue(user,0);var pool=java.util.concurrent.Executors.newFixedThreadPool(2);var gate=new java.util.concurrent.CountDownLatch(1);
  try{var consume=pool.submit(()->{gate.await();try{activation.activate(body(code));return 204;}catch(ResponseStatusException failure){return failure.getStatusCode().value();}});var revoke=pool.submit(()->{gate.await();try{activation.revoke(1,user,new TeachingActivationService.Revoke(1,"SYNTHETIC concurrent revoke"));return 200;}catch(ResponseStatusException failure){return failure.getStatusCode().value();}});gate.countDown();int consumed=consume.get(10,java.util.concurrent.TimeUnit.SECONDS),revoked=revoke.get(10,java.util.concurrent.TimeUnit.SECONDS);assertTrue(consumed==204&&revoked==409||consumed==400&&revoked==200);}finally{pool.shutdownNow();}
  int activated=db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE user_id=? AND action='SELF_ACTIVATION'",Integer.class,user),revoked=db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE user_id=? AND action='REVOKE_LINK'",Integer.class,user);assertEquals(1,activated+revoked);assertEquals(activated,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(activated,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));failure(400,()->activation.activate(body(code)));
 }
 @Test void displayedExpiryUsesTheServerClockAndExpiryNeverCreatesAnAttendanceFact(){
  long user=provision();String code=issue(user,0);assertEquals("READY",activation.status(1,user).get("state"));now.set(now.get().atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate().plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant().minusSeconds(1));assertEquals("READY",activation.status(1,user).get("state"));now.set(now.get().plusSeconds(1));assertEquals("EXPIRED",activation.status(1,user).get("state"));failure(400,()->activation.previewCode(code));assertEquals(0,db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_identities WHERE user_id=?",Integer.class,user));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));
 }

 @Test void confirmedBatchPreparationIsAllOrNothingAndDoesNotIssueCredentials(){
  var off=new TeachingActivationService(db,json,passwords,identities,intake,false,clock);var counselor=counselorSelection();String teacherScope=(String)off.previewDisabled(1,selection).get("scopeHash"),counselorScope=(String)off.previewDisabled(1,counselor).get("scopeHash");
  var teacherInput=new TeachingActivationService.Provision(selection,teacherScope,UUID.randomUUID().toString());var counselorInput=new TeachingActivationService.Provision(counselor,counselorScope,UUID.randomUUID().toString());
  var tx=new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class));
  assertThrows(ResponseStatusException.class,()->tx.execute(status->{off.provisionDisabled(1,teacherInput);off.provisionDisabled(1,counselorInput);throw new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"synthetic late batch failure");}));
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts",Integer.class));assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM users",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit",Integer.class));
  tx.execute(status->{off.provisionDisabled(1,teacherInput);off.provisionDisabled(1,counselorInput);return null;});assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts",Integer.class));assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM users WHERE status=0",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_requests",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_grants",Integer.class));
 }

}
