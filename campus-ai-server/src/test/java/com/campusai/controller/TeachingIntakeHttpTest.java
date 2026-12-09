package com.campusai.controller;

import com.campusai.dto.CreateUserRequest;
import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.mapper.*;
import com.campusai.security.*;
import com.campusai.service.impl.UserServiceImpl;
import com.campusai.teaching.*;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.*;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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

@Timeout(20)
class TeachingIntakeHttpTest {
    @Configuration @EnableTransactionManagement(proxyTargetClass=true) static class Tx {}
    UserMapper loginMapper; JdbcTemplate db; ObjectMapper json; MockMvc mvc; AnnotationConfigApplicationContext context;
    TeachingIdentityService identities; TeachingService teaching; UserServiceImpl registration;
    JwtService jwt; AuthSessionService sessions; Map<Long,String> tokens=new HashMap<>();
    final Clock clock=Clock.fixed(Instant.parse("true".equals(System.getenv("ZHONGDE_PREVIEW"))?"2026-10-16T00:40:00Z":"2026-10-16T00:25:00Z"),ZoneOffset.UTC);
    final String classId=UUID.randomUUID().toString();
    String privateDatabase,mysqlDatabase;
    @BeforeEach void setup() throws Exception {
        String url="jdbc:h2:mem:identity"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1";
        if("true".equals(System.getenv("ZHONGDE_PRIVATE_INTAKE"))){
            Path folder=Path.of("../.local/private/runtime").toAbsolutePath().normalize();Files.createDirectories(folder);Files.setPosixFilePermissions(folder,java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
            privateDatabase=folder.resolve("zhongde-"+UUID.randomUUID()).toString();url="jdbc:h2:file:"+privateDatabase+";MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE";
        }
        String databaseUser="sa",databasePassword="";
        if("true".equals(System.getenv("ZHONGDE_MYSQL"))){
            if(System.getenv("ZHONGDE_PRIVATE_INTAKE")!=null)throw new IllegalStateException("Synthetic MySQL only");
            databaseUser=System.getenv("ZHONGDE_MYSQL_USER");databasePassword=System.getenv("ZHONGDE_MYSQL_PASSWORD");
            String port=System.getenv("ZHONGDE_MYSQL_PORT");if(port==null||!port.matches("[0-9]{4,5}"))throw new IllegalStateException("Invalid loopback port");
            String schema="zhongde_synthetic_"+UUID.randomUUID().toString().replace("-","");
            mysqlDatabase=schema;
            String base="jdbc:mysql://127.0.0.1:"+port+"/";
            try(var connection=java.sql.DriverManager.getConnection(base,databaseUser,databasePassword);var statement=connection.createStatement()){statement.execute("CREATE DATABASE `"+schema+"` CHARACTER SET utf8mb4");}
            url=base+schema+"?serverTimezone=Asia/Shanghai";
        }
        var ds=new DriverManagerDataSource(url,databaseUser,databasePassword);
        db=new JdbcTemplate(ds);json=new ObjectMapper();
        db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,role VARCHAR(16),status INT,nickname VARCHAR(100),username VARCHAR(100) UNIQUE,password_hash VARCHAR(255))");
        db.execute("CREATE TABLE user_privacy_consents(user_id BIGINT PRIMARY KEY,policy_version VARCHAR(32))");
        for(int i=1;i<=9;i++) db.update("INSERT INTO users(id,school_id,role,status,nickname,username) VALUES(?,?,?,?,?,?)",i,i==9?2:1,i==1||i==8?"ADMIN":"STUDENT",1,"合成用户"+i,"identity"+i);
        for(String file:List.of("2026-10-14-teaching-attendance.sql","2026-10-15-teaching-identities.sql","2026-10-15-teaching-rosters.sql","2026-11-03-zhongde-intake.sql","2026-11-03-zhongde-selection.sql","2026-11-03-zhongde-corrections.sql","2026-11-03-zhongde-source-checks.sql","2026-11-03-zhongde-source-catalog.sql","2026-11-04-student-claim-names.sql"))
            for(String sql:Files.readString(Path.of("../deploy/migrations/"+file)).split(";")) if(!sql.isBlank()) db.execute(sql);
        var mapper=mock(UserMapper.class);loginMapper=mapper;var schools=mock(SchoolMapper.class);
        when(schools.findActiveById(1L)).thenReturn(new com.campusai.school.entity.School());
        when(mapper.findByUsername(anyString())).thenAnswer(call->{
            var list=db.queryForList("SELECT id FROM users WHERE username=?",Long.class,call.<String>getArgument(0));return list.isEmpty()?null:user(list.get(0));
        });
        when(mapper.findById(anyLong())).thenAnswer(call->user(call.getArgument(0)));
        when(mapper.insert(any())).thenAnswer(call->{
            User u=call.getArgument(0);u.setId(100L);
            return db.update("INSERT INTO users VALUES(?,?,?,?,?,?,?)",u.getId(),u.getSchoolId(),u.getRole(),u.getStatus(),u.getNickname(),u.getUsername(),u.getPasswordHash());
        });
        context=new AnnotationConfigApplicationContext();context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("intake-test",Map.of("app.teaching.intake-enabled","true")));context.register(Tx.class);
        context.registerBean(PlatformTransactionManager.class,()->new DataSourceTransactionManager(ds));
        context.registerBean(TeachingIdentityService.class,()->new TeachingIdentityService(db,true,clock));
        context.registerBean(TeachingService.class,()->new TeachingService(db,json,true,clock,context.getBean(TeachingIdentityService.class),100,1000,0,true));
        context.registerBean(UserServiceImpl.class,()->new UserServiceImpl(mapper,schools,new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4),db,context.getBean(TeachingIdentityService.class)));
        context.registerBean(TeachingSelectionService.class,()->new TeachingSelectionService(db,context.getBean(TeachingService.class),true));
        context.registerBean(TeachingIntakeService.class,()->new TeachingIntakeService(db,context.getBean(TeachingService.class),context.getBean(TeachingIdentityService.class),true));
        context.registerBean(TeachingSourceCatalog.class,()->new TeachingSourceCatalog(db));
        context.registerBean(TeachingAdminCorrectionService.class,()->new TeachingAdminCorrectionService(db,clock));
        context.refresh();identities=context.getBean(TeachingIdentityService.class);teaching=context.getBean(TeachingService.class);registration=context.getBean(UserServiceImpl.class);
        byte[] key=new byte[64];new SecureRandom().nextBytes(key);jwt=new JwtService(Base64.getEncoder().encodeToString(key),60000);sessions=mock(AuthSessionService.class);
        for(long i=1;i<=9;i++){User u=user(i);tokens.put(i,jwt.generateToken(u,"identity-"+i));when(sessions.active("identity-"+i,i,u.getRole())).thenReturn(true);}
        mvc=MockMvcBuilders.standaloneSetup(new TeachingSourceCatalogController(context.getBean(TeachingSourceCatalog.class)),new TeachingAdminCorrectionController(context.getBean(TeachingAdminCorrectionService.class),json),new TeachingAdminWorkbenchController(new TeachingAdminWorkbench(db)),new TeachingSelectionController(context.getBean(TeachingSelectionService.class),json),new TeachingIntakeController(context.getBean(TeachingIntakeService.class),json),new TeachingIdentityController(identities,json),new TeachingController(teaching,json,new TeacherAttendanceWrite(sessions)),new AdminTeachingController(teaching,json),new UserController(registration))
                .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ApiBoundaryFilter("http://localhost:5173")).addInterceptors(new JwtInterceptor(jwt,sessions)).build();
        teaching.createClass(1,new TeachingService.ClassInput(classId,"合成学院","合成班",List.of(new TeachingService.Member("synthetic-2","合成同学",2L))));
    }
    User user(long id) {
        var rows=db.query("SELECT * FROM users WHERE id=?",(r,n)->{User u=new User();u.setId(r.getLong("id"));u.setSchoolId(r.getLong("school_id"));u.setRole(r.getString("role"));u.setStatus(r.getInt("status"));u.setUsername(r.getString("username"));u.setNickname(r.getString("nickname"));u.setPasswordHash(r.getString("password_hash"));return u;},id);
        return rows.isEmpty()?null:rows.get(0);
    }
    @AfterEach void close()throws Exception{if(context!=null)context.close();if(mysqlDatabase!=null&&db!=null)try(var connection=db.getDataSource().getConnection();var statement=connection.createStatement()){statement.execute("DROP DATABASE `"+mysqlDatabase+"`");}}
    MockHttpServletRequestBuilder auth(long actor,MockHttpServletRequestBuilder req){return req.header("Authorization","Bearer "+tokens.get(actor));}
    JsonNode send(long actor,MockHttpServletRequestBuilder req,Object data,int code) throws Exception {
        var result=mvc.perform(auth(actor,req).contentType("application/json").content(json.writeValueAsString(data))).andExpect(status().is(code)).andExpect(header().string("Cache-Control","no-store")).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }
    JsonNode apply(long actor,String role,int revision) throws Exception {return send(actor,post("/api/account/teaching-identities"),new TeachingIdentityService.Apply(role,revision),200);}
    JsonNode review(long actor,JsonNode row,String decision,String reason,int code) throws Exception {
        return send(actor,post("/api/admin/teaching-identities/"+row.get("id").asString()+"/review"),new TeachingIdentityService.Review(row.get("revision").asInt(),decision,reason),code);
    }
    TeachingService.CourseInput course(long teacher){return new TeachingService.CourseInput(UUID.randomUUID().toString(),classId,teacher,"合成课程","合成学期",LocalDate.of(2026,9,7),5,"08:30","10:05",List.of(1),"合成教室");}

    TeachingIntakeService.Intake intake(String status) {
        return new TeachingIntakeService.Intake(List.of(new TeachingIntakeService.Student("SYN-12","合成甲",2,status),new TeachingIntakeService.Student("SYN-13","合成乙",2,"active")),List.of(new TeachingIntakeService.Candidate("source-1",2,"合成课程","SYN.01","同名教师",5,1,2,"6","模拟教室")));
    }
    String candidate(){return TeachingIntakeService.id(1,"candidate","source-1");}
    @Test void existingAccountNameAndNumberMatchRemainsPendingAndMismatchesCannotBeApproved()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        var wrong=new TeachingSelectionService.Claim("SYN-12",0,"合成错误姓名");send(6,post("/api/teaching/selection/claim"),wrong,200);send(6,post("/api/teaching/selection/claim"),wrong,200);
        var own=send(6,get("/api/teaching/selection"),null,200);assertEquals("PENDING",own.path("claimStatus").asText());assertEquals("合成错误姓名",own.path("claimName").asText());assertFalse(own.has("identity"));assertFalse(own.toString().contains("合成甲"));assertFalse(own.path("bound").asBoolean());assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_claim_name_evidence",Integer.class));
        send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"合成独立身份记录",1),409);assertNull(db.queryForObject("SELECT user_id FROM teaching_students WHERE student_number='SYN-12'",Long.class));
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12",1,"合成甲"),200);send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"合成旧版核验",1),409);
        send(6,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"姓名已匹配不等于身份",2),403);
        send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"合成管理员当面核验",2),200);own=send(6,get("/api/teaching/selection"),null,200);assertTrue(own.path("bound").asBoolean());assertEquals("合成甲",own.path("identity").path("name").asText());assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_claim_name_evidence",Integer.class));
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-13",3,"合成乙"),409);assertEquals(6L,db.queryForObject("SELECT user_id FROM teaching_students WHERE student_number='SYN-12'",Long.class));
    }
    @Test void bindingUsesTheUniqueActiveMembershipInsteadOfTheLegacyRosterClass()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);String student=TeachingIntakeService.id(1,"student","SYN-12"),active=TeachingIntakeService.id(1,"class","2");
        db.update("UPDATE teaching_students SET class_id=? WHERE id=?",classId,student);
        var selection=context.getBean(TeachingSelectionService.class);selection.claim(6,new TeachingSelectionService.Claim("SYN-12",0,"合成甲"));selection.review(1,6,new TeachingSelectionService.Review(true,"合成活跃学籍独立核验",1));
        var own=send(6,get("/api/teaching/selection"),null,200);assertTrue(own.path("bound").asBoolean());assertEquals(db.queryForObject("SELECT name FROM teaching_classes WHERE id=?",String.class,active),own.path("identity").path("class_name").asText());
        assertEquals(classId,db.queryForObject("SELECT class_id FROM teaching_students WHERE id=?",String.class,student));assertEquals(6L,new AcademicLoginResolver(db,true).resolve("SYN-12","STUDENT"));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit WHERE student_id=?",Integer.class,student));
    }
    @Test void ambiguousActiveMembershipCannotBeApprovedOrExposeAnotherIdentity()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);String student=TeachingIntakeService.id(1,"student","SYN-12");
        db.update("INSERT INTO teaching_intake_memberships(school_id,student_id,class_id,status) VALUES(1,?,?,'active')",student,classId);var selection=context.getBean(TeachingSelectionService.class);selection.claim(6,new TeachingSelectionService.Claim("SYN-12",0,"合成甲"));
        var failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->selection.review(1,6,new TeachingSelectionService.Review(true,"合成独立审核",1)));assertEquals(409,failure.getStatusCode().value());assertNull(db.queryForObject("SELECT user_id FROM teaching_students WHERE id=?",Long.class,student));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit WHERE student_id=?",Integer.class,student));
        var own=send(6,get("/api/teaching/selection"),null,200);assertFalse(own.path("bound").asBoolean());assertFalse(own.has("identity"));assertEquals("PENDING",own.path("claimStatus").asText());
    }
    @Test void alreadyLinkedIdentityUsesThePrimaryClassAlongsideASecondActiveMembership() throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        String student=TeachingIntakeService.id(1,"student","SYN-12");
        String primaryClass=TeachingIntakeService.id(1,"class","2");
        var selection=context.getBean(TeachingSelectionService.class);
        selection.claim(6,new TeachingSelectionService.Claim("SYN-12",0,"合成甲"));
        selection.review(1,6,new TeachingSelectionService.Review(true,"合成学籍核验",1));
        db.update("INSERT INTO teaching_intake_memberships(school_id,student_id,class_id,status) VALUES(1,?,?,'active')",student,classId);

        var own=send(6,get("/api/teaching/selection"),null,200);
        assertTrue(own.path("bound").asBoolean());
        assertEquals("APPROVED",own.path("claimStatus").asText());
        assertEquals(db.queryForObject("SELECT name FROM teaching_classes WHERE id=?",String.class,primaryClass),
                own.path("identity").path("class_name").asText());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit WHERE student_id=?",Integer.class,student));
    }
    CreateUserRequest studentRegistration(){var in=new CreateUserRequest();in.setUsername("student_00000000000040008000000000000100");in.setNickname("同学");in.setPassword("Synthetic-private-82");in.setSchoolId(1L);in.setTeachingIdentity("STUDENT");in.setPrivacyAccepted(true);in.setPolicyVersion(PrivacyPolicyVersion.CURRENT);in.setStudentNumber("SYN-12");in.setStudentName("合成甲");return in;}
    @Test void studentRegistrationCreatesOnlyAnOrdinaryAccountAndPendingClaimAtomically()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);var input=studentRegistration();mvc.perform(post("/api/users").contentType("application/json").content(json.writeValueAsString(input))).andExpect(status().isGone());
        var response=json.valueToTree(com.campusai.dto.UserResponse.from(registration.register(input)));assertFalse(response.has("studentNumber"));assertFalse(response.has("studentName"));assertEquals("同学",response.path("nickname").asText());assertEquals("STUDENT",response.path("role").asText());
        assertEquals("PENDING",db.queryForObject("SELECT status FROM teaching_student_claims WHERE user_id=100",String.class));assertEquals("合成甲",db.queryForObject("SELECT claimed_name FROM teaching_claim_name_evidence WHERE user_id=100",String.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE user_id=100",Integer.class));assertTrue(teaching.access(100).views().isEmpty());assertNull(new AcademicLoginResolver(db,true).resolve("SYN-12","STUDENT"));
        var login=new com.campusai.service.impl.AuthServiceImpl(loginMapper,new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4),new AcademicLoginResolver(db,true));var credentials=new com.campusai.dto.LoginRequest();credentials.setUsername("SYN-12");credentials.setIdentifierType("STUDENT");credentials.setPassword(input.getPassword());assertThrows(com.campusai.exception.InvalidCredentialsException.class,()->login.login(credentials));credentials.setUsername(input.getUsername());credentials.setIdentifierType("USERNAME");assertEquals(100L,login.login(credentials).getId());
        context.getBean(TeachingSelectionService.class).review(1,100,new TeachingSelectionService.Review(true,"合成管理员独立核验",1));assertEquals(100L,new AcademicLoginResolver(db,true).resolve("SYN-12","STUDENT"));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents WHERE user_id=100",Integer.class));credentials.setUsername("SYN-12");credentials.setIdentifierType("STUDENT");assertEquals(100L,login.login(credentials).getId());credentials.setPassword("合成甲");assertThrows(com.campusai.exception.InvalidCredentialsException.class,()->login.login(credentials));
    }
    @Test void lateStudentClaimFailureRollsBackRegistrationConsentAndBothAuditStreams()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);db.execute("ALTER TABLE teaching_claim_name_evidence ADD CONSTRAINT synthetic_late_claim_failure CHECK(revision<0)");assertThrows(org.springframework.dao.DataAccessException.class,()->registration.register(studentRegistration()));assertEquals(9,db.queryForObject("SELECT COUNT(*) FROM users",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM user_privacy_consents",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_student_claims",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_claim_versions",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit",Integer.class));
    }
    @Test void unavailableNameMigrationFailsClosedWithoutBreakingOrdinaryRegistration()throws Exception {
        db.execute("DROP TABLE teaching_claim_name_evidence");assertFalse(context.getBean(TeachingSelectionService.class).nameClaimsAvailable());var error=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->registration.register(studentRegistration()));assertEquals(503,error.getStatusCode().value());assertEquals(9,db.queryForObject("SELECT COUNT(*) FROM users",Integer.class));var normal=studentRegistration();normal.setStudentName(null);normal.setStudentNumber(null);assertNotNull(registration.register(normal));assertTrue(teaching.access(100).views().isEmpty());
    }
    @Test void concurrentStudentReviewsBindOneAccountAndTheOtherCannotTakeItOver()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);var selection=context.getBean(TeachingSelectionService.class);for(long user:List.of(6L,7L))selection.claim(user,new TeachingSelectionService.Claim("SYN-12",0,"合成甲"));var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
        try{List<Future<Integer>> results=new ArrayList<>();for(long user:List.of(6L,7L))results.add(pool.submit(()->{gate.await();try{selection.review(1,user,new TeachingSelectionService.Review(true,"合成独立身份核验",1));return 200;}catch(org.springframework.web.server.ResponseStatusException failure){return failure.getStatusCode().value();}}));gate.countDown();var statuses=new ArrayList<>(List.of(results.get(0).get(10,TimeUnit.SECONDS),results.get(1).get(10,TimeUnit.SECONDS)));Collections.sort(statuses);assertEquals(List.of(200,409),statuses);}finally{pool.shutdownNow();}
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE student_number='SYN-12' AND user_id IS NOT NULL",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit WHERE student_id='"+TeachingIntakeService.id(1,"student","SYN-12")+"'",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_student_claims WHERE status='APPROVED'",Integer.class));
    }
    @Test void administrativeUnbindAndRestoreImmediatelyChangesOwnAccessAndPreservesAttendanceHistory()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);var role=apply(4,"TEACHER",0);review(1,role,"APPROVE","合成教师审核",200);String clazz=TeachingIntakeService.id(1,"class","2"),first=TeachingIntakeService.id(1,"student","SYN-12"),second=TeachingIntakeService.id(1,"student","SYN-13"),course=UUID.randomUUID().toString();
        teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,clazz,4L,"合成历史课程","合成学期",LocalDate.of(2026,9,7),5,"08:30","10:05",List.of(1),"合成教室"),"合成2班",List.of(first,second)));String lesson=db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,course);db.update("UPDATE teaching_attendance SET status='ON_TIME' WHERE lesson_id=? AND student_id=?",lesson,first);
        var selection=context.getBean(TeachingSelectionService.class);selection.claim(6,new TeachingSelectionService.Claim("SYN-12",0,"合成甲"));selection.review(1,6,new TeachingSelectionService.Review(true,"合成管理员当面核验",1));var own=send(6,get("/api/teaching/lessons/"+lesson).param("view","STUDENT"),null,200);assertEquals(1,own.path("entries").size());assertEquals("ON_TIME",own.path("entries").get(0).path("status").asText());send(7,get("/api/teaching/lessons/"+lesson).param("view","STUDENT"),null,403);
        assertEquals(409,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->teaching.bindMember(1,second,new TeachingService.AccountBinding(6L,null))).getStatusCode().value());teaching.bindMember(1,first,new TeachingService.AccountBinding(null,6L));send(6,get("/api/teaching/lessons/"+lesson).param("view","STUDENT"),null,403);assertNull(new AcademicLoginResolver(db,true).resolve("SYN-12","STUDENT"));
        teaching.bindMember(1,first,new TeachingService.AccountBinding(6L,null));assertEquals(6L,new AcademicLoginResolver(db,true).resolve("SYN-12","STUDENT"));own=send(6,get("/api/teaching/lessons/"+lesson).param("view","STUDENT"),null,200);assertEquals("ON_TIME",own.path("entries").get(0).path("status").asText());assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance WHERE lesson_id=?",Integer.class,lesson));assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit WHERE student_id=?",Integer.class,first));
    }
    @Test void spreadsheetErrorCannotBecomeAnImportedOrClaimedAcademicIdentity()throws Exception {
        int before=db.queryForObject("SELECT COUNT(*) FROM teaching_students",Integer.class);
        var invalid=new TeachingIntakeService.Intake(List.of(new TeachingIntakeService.Student("SYN-VALID","合成有效",2,"active"),new TeachingIntakeService.Student("#N/A","合成错误学号",2,"active")),List.of());
        send(1,post("/api/admin/teaching/intake"),invalid,400);assertEquals(before,db.queryForObject("SELECT COUNT(*) FROM teaching_students",Integer.class));
        send(3,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("#N/A"),400);assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_student_claims",Integer.class));
        String existing=UUID.randomUUID().toString();db.update("INSERT INTO teaching_students(id,school_id,class_id,student_number,name) VALUES(?,1,?,'#N/A','合成历史错误行')",existing,classId);
        assertEquals(400,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->teaching.bindMember(1,existing,new TeachingService.AccountBinding(3L,null))).getStatusCode().value());assertNull(db.queryForObject("SELECT user_id FROM teaching_students WHERE id=?",Long.class,existing));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
    }
    @Test void officialSportsRosterRequiresExplicitVerificationWithoutStudentSelection()throws Exception {
        var sport=new TeachingIntakeService.Candidate("sport",2,"体育一","PE.1","同名教师",5,1,2,"6","操场");
        send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(intake("active").students(),List.of(sport)),200);
        String key=TeachingIntakeService.id(1,"candidate","sport");
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12"),200);
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12"),200);
        assertNull(db.queryForObject("SELECT user_id FROM teaching_students WHERE student_number='SYN-12'",Long.class));
        send(6,get("/api/admin/teaching/student-claims"),null,403);
        send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"合成线下证据"),200);
        send(3,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12"),200);
        send(1,post("/api/admin/teaching/student-claims/3/review"),new TeachingSelectionService.Review(true,"不得抢占"),409);
        send(6,post("/api/teaching/selection/choice"),Map.of("teachingCode","PE.1"),410);
        send(6,post("/api/teaching/selection/change-requests"),Map.of(),410);
        send(1,post("/api/admin/teaching/intake/"+key+"/open-sport"),Map.of(),410);
        send(1,post("/api/admin/teaching/intake/"+key+"/enroll-selected"),Map.of(),410);
        send(1,post("/api/admin/teaching/sport-changes/obsolete/review"),Map.of(),410);
        review(1,apply(4,"TEACHER",0),"APPROVE","synthetic independent verification",200);
        String selected=db.queryForObject("SELECT id FROM teaching_students WHERE user_id=6",String.class);
        var checked=approval(4,List.of(selected));
        var unchecked=new TeachingIntakeService.Approval(4,checked.employeeNumber(),checked.evidenceRef(),checked.firstMonday(),checked.startTime(),checked.endTime(),checked.semester(),checked.studentIds(),false);
        send(1,post("/api/admin/teaching/intake/"+key+"/publish"),unchecked,400);
        String course=send(1,post("/api/admin/teaching/intake/"+key+"/publish"),checked,200).get("courseId").asString();
        assertEquals(List.of(selected),db.queryForList("SELECT student_id FROM teaching_course_members WHERE course_id=?",String.class,course));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_sport_choices",Integer.class));
        send(1,post("/api/admin/teaching/intake"),intake("transfer_out"),200);
        assertEquals(false,context.getBean(TeachingSelectionService.class).mine(6).get("bound"));
    }
    @Test void correctionsAreVersionedAuditedAndNeverRebindApprovedIdentity()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("WRONG",0),200);
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12",1),200);
        send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"stale",1),409);
        send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(false,"verify again",2),200);
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12",2),409);
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12",3),200);
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12",3),200);
        assertNull(db.queryForObject("SELECT user_id FROM teaching_students WHERE student_number='SYN-12'",Long.class));
        send(6,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"self",4),403);
        send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"independent proof",4),200);
        send(1,post("/api/admin/teaching/student-claims/6/review"),new TeachingSelectionService.Review(true,"independent proof",4),200);
        send(6,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-13",5),409);
        assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit WHERE user_id=6",Integer.class));
        assertEquals(6L,db.queryForObject("SELECT user_id FROM teaching_students WHERE student_number='SYN-12'",Long.class));
        for(int repeat=0;repeat<2;repeat++)for(String sql:Files.readString(Path.of("../deploy/migrations/2026-11-03-zhongde-corrections.sql")).split(";"))if(!sql.isBlank())db.execute(sql);
        assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit WHERE user_id=6",Integer.class));
    }
    @Test void reviewedIdentifiersRequireOriginalPasswordAndFailClosed()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        var encoder=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4);
        db.update("UPDATE users SET password_hash=? WHERE id IN (3,4)",encoder.encode("synthetic-secret"));
        var resolver=new AcademicLoginResolver(db,true);var login=new com.campusai.service.impl.AuthServiceImpl(loginMapper,encoder,resolver);
        var req=new com.campusai.dto.LoginRequest();req.setUsername("SYN-12");req.setIdentifierType("STUDENT");req.setPassword("synthetic-secret");
        assertThrows(com.campusai.exception.InvalidCredentialsException.class,()->login.login(req));
        send(3,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("SYN-12"),200);assertNull(resolver.resolve("SYN-12","STUDENT"));
        send(1,post("/api/admin/teaching/student-claims/3/review"),new TeachingSelectionService.Review(true,"synthetic proof"),200);
        assertEquals(3L,login.login(req).getId());req.setPassword("wrong");assertThrows(com.campusai.exception.InvalidCredentialsException.class,()->login.login(req));
        review(1,apply(4,"TEACHER",0),"APPROVE","synthetic",200);assertNull(resolver.resolve("EMP-4","EMPLOYEE"));
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),approval(4,students()),200);
        req.setUsername("EMP-4");req.setIdentifierType("EMPLOYEE");req.setPassword("synthetic-secret");assertEquals(4L,login.login(req).getId());
        req.setPassword("wrong");assertThrows(com.campusai.exception.InvalidCredentialsException.class,()->login.login(req));
        assertNull(resolver.resolve("ACCOUNT:4","EMPLOYEE"));assertNull(new AcademicLoginResolver(db,false).resolve("EMP-4","EMPLOYEE"));
        db.update("UPDATE teaching_identities SET status='REJECTED' WHERE user_id=4");assertNull(resolver.resolve("EMP-4","EMPLOYEE"));
        db.update("UPDATE teaching_identities SET status='APPROVED' WHERE user_id=4");
        db.update("INSERT INTO teaching_identities(id,school_id,user_id,requested_role,status,revision,requested_at) VALUES(?,2,9,'TEACHER','APPROVED',1,CURRENT_TIMESTAMP)",UUID.randomUUID().toString());
        db.update("INSERT INTO teaching_verified_staff VALUES(2,9,'EMP-4',8,'synthetic ambiguity')");assertNull(resolver.resolve("EMP-4","EMPLOYEE"));
    }
    @Test void fourClassCombinedLessonAndScopedCounselorWithAlternativeIdentityEvidence()throws Exception {
        List<TeachingIntakeService.Student> people=new ArrayList<>();List<TeachingIntakeService.Candidate> candidates=new ArrayList<>();
        for(int n=1;n<=4;n++){people.add(new TeachingIntakeService.Student("CLASS-"+n,"合成学生"+n,n,"active"));candidates.add(new TeachingIntakeService.Candidate("combined-"+n,n,"合成合班课","JOINT.FOUR","合成任课标签",5,1,2,"6,7","合成D-210"));}
        people.add(new TeachingIntakeService.Student("TRANSFER-12","合成转出",2,"transfer_out"));send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(people,candidates),200);
        review(1,apply(4,"TEACHER",0),"APPROVE","synthetic teacher",200);
        String key=TeachingIntakeService.id(1,"candidate","combined-1");var a=approval(4,students());
        send(4,post("/api/admin/teaching/intake/"+key+"/publish"),a,403);
        var approved=new TeachingIntakeService.Approval(4,"","synthetic alternative proof",a.firstMonday(),a.startTime(),a.endTime(),a.semester(),a.studentIds(),true,false,false,true);
        send(1,post("/api/admin/teaching/intake/"+key+"/publish"),approved,200);
        assertEquals("ACCOUNT:4",db.queryForObject("SELECT employee_number FROM teaching_verified_staff WHERE user_id=4",String.class));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_course_members",Integer.class));
        assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE student_number LIKE 'CLASS-%' AND user_id IS NULL",Integer.class));
        var lessons=teaching.lessons(4,"TEACHER",LocalDate.of(2026,10,16),LocalDate.of(2026,10,23));assertEquals(2,lessons.size());var lesson=lessons.get(0);
        assertTrue(lesson.className().contains("1班")&&lesson.className().contains("4班"));assertEquals("合成D-210",lesson.room());
        assertEquals(4,send(4,get("/api/teaching/lessons/"+lesson.id()).param("view","TEACHER"),null,200).get("entries").size());
        for(int actor:List.of(6,7))review(1,apply(actor,"COUNSELOR",0),"APPROVE","synthetic counselor",200);
        for(int n=1;n<=4;n++)teaching.grant(1,new TeachingService.GrantInput(6L,"COUNSELOR",TeachingIntakeService.id(1,"class",String.valueOf(n))),false);
        teaching.grant(1,new TeachingService.GrantInput(7L,"COUNSELOR",TeachingIntakeService.id(1,"class","1")),false);
        assertEquals(4,send(6,get("/api/teaching/lessons/"+lesson.id()).param("view","COUNSELOR"),null,200).get("entries").size());
        assertEquals(1,send(7,get("/api/teaching/lessons/"+lesson.id()).param("view","COUNSELOR"),null,200).get("entries").size());
        send(9,get("/api/teaching/lessons/"+lesson.id()).param("view","COUNSELOR"),null,403);send(5,get("/api/teaching/lessons/"+lesson.id()).param("view","TEACHER"),null,403);
        String student=db.queryForObject("SELECT id FROM teaching_students WHERE student_number='CLASS-1'",String.class);
        send(4,put("/api/teaching/lessons/"+lesson.id()+"/attendance"),new TeachingService.RollCall(lesson.revision(),List.of(new TeachingService.Mark(student,"ON_TIME")),"",false),200);
        send(3,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("CLASS-1"),200);send(1,post("/api/admin/teaching/student-claims/3/review"),new TeachingSelectionService.Review(true,"synthetic proof"),200);
        var own=send(3,get("/api/teaching/lessons/"+lesson.id()).param("view","STUDENT"),null,200);assertEquals(1,own.get("entries").size());assertEquals("ON_TIME",own.get("entries").get(0).get("status").asString());
        assertEquals("UNKNOWN",send(3,get("/api/teaching/lessons/"+lessons.get(1).id()).param("view","STUDENT"),null,200).get("entries").get(0).get("status").asString());
        send(6,put("/api/teaching/lessons/"+lesson.id()+"/attendance"),new TeachingService.RollCall(lesson.revision(),List.of(new TeachingService.Mark(student,"ABSENT")),"",false),403);
    }
    @Test void adminReviewRetainsAllClassesWhileOrdinaryUsersCannotInspectSources()throws Exception {
        var people=new ArrayList<TeachingIntakeService.Student>();var candidates=new ArrayList<TeachingIntakeService.Candidate>();
        for(int n=1;n<=4;n++){people.add(new TeachingIntakeService.Student("PILOT-"+n,"合成学生"+n,n,"active"));candidates.add(new TeachingIntakeService.Candidate("pilot-"+n,n,"合成合班课","JOINT.PILOT","合成教师",5,1,2,"6","合成教室"));}
        send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(people,candidates),200);
        review(1,apply(4,"TEACHER",0),"APPROVE","synthetic proof",200);
        var adminReview=new TeachingIntakeService(db,teaching,identities,true,2);
        String key=TeachingIntakeService.id(1,"candidate","pilot-2");
        assertEquals(4,adminReview.candidates(1).size());assertEquals(4,adminReview.members(1,key).size());
        assertTrue(adminReview.candidates(1).get(0).containsKey("class_name"));assertTrue(adminReview.members(1,key).get(0).containsKey("bound_user_id"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->adminReview.candidates(4));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->adminReview.members(3,key));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->adminReview.candidates(9));
        var tooWide=approval(4,students());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->adminReview.publish(1,key,new TeachingIntakeService.Approval(tooWide.teacherId(),tooWide.employeeNumber(),tooWide.evidenceRef(),tooWide.firstMonday(),tooWide.startTime(),tooWide.endTime(),tooWide.semester(),tooWide.studentIds(),true,false,false,true)));
        var a=approval(4,db.queryForList("SELECT student_id FROM teaching_intake_memberships WHERE class_id=? AND status='active'",String.class,TeachingIntakeService.id(1,"class","2")));
        adminReview.publish(1,key,new TeachingIntakeService.Approval(a.teacherId(),a.employeeNumber(),a.evidenceRef(),a.firstMonday(),a.startTime(),a.endTime(),a.semester(),a.studentIds(),true,false,false,true));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_course_members",Integer.class));
        assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_candidates WHERE status='PENDING'",Integer.class));
        assertEquals(1,adminReview.candidates(1).stream().filter(row->row.get("teacher_user_id")!=null).count());
        var lesson=teaching.lessons(4,"TEACHER",LocalDate.of(2026,10,16),LocalDate.of(2026,10,16)).get(0);
        assertEquals(1,send(4,get("/api/teaching/lessons/"+lesson.id()).param("view","TEACHER"),null,200).get("entries").size());
        send(5,get("/api/teaching/lessons/"+lesson.id()).param("view","TEACHER"),null,403);
    }
    @Test void adminWorkbenchRoleMatrixAndAuditedCorrection()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);review(1,apply(4,"TEACHER",0),"APPROVE","synthetic",200);send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),approval(4,students()),200);
        var options=send(1,get("/api/admin/teaching/workbench/options"),null,200);assertTrue(options.get("students").size()>=2);
        var request=get("/api/admin/teaching/workbench/lessons").param("from","2026-10-16").param("to","2026-10-16");var lessons=send(1,request,null,200);assertEquals(1,lessons.size());String lesson=lessons.get(0).get("id").asString(),student=students().get(0);
        var detail=send(1,get("/api/admin/teaching/workbench/lessons/"+lesson),null,200);assertEquals(2,detail.get("total").asInt());
        assertEquals(1,send(1,get("/api/admin/teaching/workbench/lessons/"+lesson).param("studentId",student),null,200).get("total").asInt());
        send(1,get("/api/admin/teaching/workbench/statistics").param("from","2026-10-16").param("to","2026-10-16"),null,200);
        for(long actor:List.of(3L,4L,6L,9L)){send(actor,get("/api/admin/teaching/workbench/options"),null,403);send(actor,get("/api/admin/teaching/workbench/lessons/"+lesson),null,403);}
        var input=new TeachingAdminCorrectionService.Correction(student,0,"UNKNOWN","ON_TIME","管理员核对真实证据",UUID.randomUUID().toString());
        // The fixture clock is five minutes before class; a future attendance fact must fail.
        send(1,post("/api/admin/teaching/lessons/"+lesson+"/correction"),input,409);
        db.update("UPDATE teaching_lessons SET starts_at=? WHERE id=?",java.sql.Timestamp.from(clock.instant().minusSeconds(60)),lesson);
        send(4,post("/api/admin/teaching/lessons/"+lesson+"/correction"),input,403);
        send(1,post("/api/admin/teaching/lessons/"+lesson+"/correction"),input,204);
        send(1,post("/api/admin/teaching/lessons/"+lesson+"/correction"),input,204);
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE actor_id=1 AND id=?",Integer.class,input.requestId()));
        send(1,post("/api/admin/teaching/lessons/"+lesson+"/correction"),new TeachingAdminCorrectionService.Correction(student,0,"UNKNOWN","ABSENT","stale",UUID.randomUUID().toString()),409);
        assertEquals("ON_TIME",send(1,get("/api/admin/teaching/workbench/lessons/"+lesson).param("studentId",student),null,200).get("items").get(0).get("status").asString());
        var records=send(1,get("/api/admin/teaching/workbench/records").param("from","2026-10-16").param("to","2026-10-16").param("teacherId","4").param("delegated","true"),null,200);assertEquals(1,records.get("total").asInt());assertEquals(1,records.get("items").get(0).get("actor_id").asInt());assertEquals(4,records.get("items").get(0).get("teacher_id").asInt());
        send(4,get("/api/admin/teaching/workbench/records").param("from","2026-10-16").param("to","2026-10-16"),null,403);

    }
    @Test void sourceVerificationDoesNotCreateIdentityOrCourseAccess()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        db.update("INSERT INTO teaching_intake_source_checks(candidate_id,school_id,source_sha256,fields_sha256,evidence_ref,checked_by) VALUES(?,1,?,?,?,?)",candidate(),"a".repeat(64),"b".repeat(64),"synthetic source audit","SOURCE_AUDIT");
        var status=send(1,get("/api/teaching/intake-status"),null,200);assertEquals(1,status.get("sourceVerified").asInt());assertEquals(1,status.get("pending").asInt());
        var c=send(1,get("/api/admin/teaching/intake/candidates"),null,200).get(0);assertFalse(c.get("source_checked_at").isNull());assertTrue(c.get("teacher_user_id").isNull());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_verified_staff",Integer.class));assertTrue(teaching.access(4).views().isEmpty());
        send(4,get("/api/admin/teaching/intake/candidates"),null,403);
    }

    @Test void sourceCatalogExplicitlyLinksCoursesProfilesAndActiveMembersWithoutGrantingAccounts()throws Exception {
        var people=List.of(new TeachingIntakeService.Student("CAT-1","合成甲",1,"active"),new TeachingIntakeService.Student("CAT-2","合成乙",2,"active"),new TeachingIntakeService.Student("CAT-12","合成转出",2,"transfer_out"));
        var candidates=List.of(new TeachingIntakeService.Candidate("cat-1",1,"合成课程","CAT.01","合成教师",1,1,2,"1-5","合成教室"),new TeachingIntakeService.Candidate("cat-2",2,"合成课程","CAT.01","合成教师",1,1,2,"1-5","合成教室"));
        send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(people,candidates),200);
        String course=TeachingIntakeService.id(1,"source-course",ZhongdeBellSchedule.TERM+":CAT.01");
        for(int n=1;n<=2;n++){String candidate=TeachingIntakeService.id(1,"candidate","cat-"+n);db.update("INSERT INTO teaching_intake_source_checks(candidate_id,school_id,source_sha256,fields_sha256,evidence_ref,checked_by) VALUES(?,1,?,?,?,?)",candidate,"a".repeat(64),"b".repeat(64),"synthetic","SOURCE");}
        // A student linked by two source arrangements must appear once; the live membership is authoritative.
        String first=db.queryForObject("SELECT id FROM teaching_students WHERE student_number='CAT-1'",String.class);db.update("INSERT INTO teaching_intake_memberships(school_id,student_id,class_id,status) VALUES(1,?,?,'active')",first,TeachingIntakeService.id(1,"class","2"));
        send(1,post("/api/admin/teaching/catalog/reconcile"),null,200);send(1,post("/api/admin/teaching/catalog/reconcile"),null,200);
        var summary=send(1,get("/api/admin/teaching/catalog/summary"),null,200);assertEquals(1,summary.get("subjects").asInt());assertEquals(1,summary.get("teachingGroups").asInt());assertEquals(2,summary.get("arrangements").asInt());assertEquals(1,db.queryForObject("SELECT linked_by FROM teaching_source_courses WHERE id=?",Integer.class,course));assertEquals(2,summary.get("activeStudents").asInt());assertEquals(2,summary.get("studentCourseLinks").asInt());assertEquals(0,summary.get("teacherAccountMappings").asInt());assertEquals(0,summary.get("formalCourses").asInt());
        var catalog=send(1,get("/api/admin/teaching/catalog"),null,200);assertEquals(1,catalog.get("total").asInt());assertEquals(2,catalog.get("items").get(0).get("members").asInt());
        var detail=send(1,get("/api/admin/teaching/catalog/"+course),null,200);assertEquals(2,detail.get("total").asInt());assertEquals(1,detail.get("arrangements").size());assertEquals(2,detail.get("arrangements").get(0).get("classes").size());assertFalse(detail.get("accountAccessGranted").asBoolean());
        assertEquals(0,send(1,get("/api/admin/teaching/catalog").param("search","not-there"),null,200).get("total").asInt());
        for(long actor:List.of(3L,4L,9L)){send(actor,get("/api/admin/teaching/catalog/summary"),null,403);send(actor,get("/api/admin/teaching/catalog/"+course),null,403);}
        db.update("UPDATE users SET role='ADMIN' WHERE id=9");assertThrows(org.springframework.web.server.ResponseStatusException.class,()->new TeachingSourceCatalog(db).detail(9,course,null,0));
        assertTrue(teaching.access(4).views().isEmpty());assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));
    }
    @Test void sourcePublishedLessonsAreAdminUsableWithoutGrantingTeachersAndBindWithoutRebuilding()throws Exception {
        var people=List.of(new TeachingIntakeService.Student("PUB-1","合成一",1,"active"),new TeachingIntakeService.Student("PUB-2","合成二",2,"active"),new TeachingIntakeService.Student("PUB-12","合成转出",2,"transfer_out"));
        var candidates=List.of(new TeachingIntakeService.Candidate("pub-1",1,"合成已核课","PUB.01","合成课表教师",1,1,2,"1-5","合成教室"),new TeachingIntakeService.Candidate("pub-2",2,"合成已核课","PUB.01","合成课表教师",1,1,2,"1-5","合成教室"));
        send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(people,candidates),200);
        for(int n=1;n<=2;n++)db.update("INSERT INTO teaching_intake_source_checks(candidate_id,school_id,source_sha256,fields_sha256,evidence_ref,checked_by) VALUES(?,1,?,?,?,?)",TeachingIntakeService.id(1,"candidate","pub-"+n),"a".repeat(64),"b".repeat(64),"synthetic","SOURCE");
        send(1,post("/api/admin/teaching/catalog/reconcile"),null,200);
        review(1,apply(4,"TEACHER",0),"APPROVE","合成独立角色审核",200);
        String clazz=TeachingIntakeService.id(1,"class","2"),candidate=TeachingIntakeService.id(1,"candidate","pub-2"),course=UUID.randomUUID().toString(),member=db.queryForObject("SELECT id FROM teaching_students WHERE student_number='PUB-2'",String.class);
        teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,clazz,4L,"合成已核课",ZhongdeBellSchedule.TERM,ZhongdeBellSchedule.FIRST_MONDAY,1,"08:30","10:05",List.of(1,2,3,4,5),"合成教室"),"合成2班",List.of(member)));
        db.update("UPDATE teaching_courses SET teacher_id=NULL WHERE id=?",course);
        db.update("INSERT INTO teaching_source_publications(candidate_id,school_id,course_id,class_id,evidence_ref) VALUES(?,1,?,?,?)",candidate,course,clazz,"synthetic verified source");
        db.update("UPDATE teaching_intake_candidates SET published_course_id=? WHERE id=?",course,candidate);
        String profile=TeachingIntakeService.id(1,"teacher-label","合成课表教师");
        var analytics=new TeachingAnalyticsService(db,teaching,true);
        var filter=new TeachingAnalyticsService.Filter("ADMIN",LocalDate.of(2026,9,7),LocalDate.of(2026,10,6),null,null,null);
        var teacherRows=(List<Map<String,Object>>)analytics.teachers(1,filter,0).get("items");
        assertEquals(1,teacherRows.size());assertEquals("profile:"+profile,teacherRows.get(0).get("teacher_key"));
        assertEquals(5L,teacherRows.get(0).get("expected"));
        var scoped=new TeachingAnalyticsService.Filter("ADMIN",filter.from(),filter.to(),null,null,null,"profile:"+profile);
        assertEquals(5L,((Map<?,?>)analytics.overview(1,scoped).get("summary")).get("expected"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->analytics.teachers(4,filter,0));

        var lessons=send(1,get("/api/admin/teaching/workbench/lessons").param("from","2026-09-07").param("to","2026-10-06").param("sourceTeacherId",profile),null,200);assertEquals(5,lessons.size());assertEquals("合成课表教师",lessons.get(0).get("teacher").asString());
        String lesson=lessons.get(0).get("id").asString();assertTrue(teaching.access(4).views().isEmpty());
        var roster=send(1,get("/api/admin/teaching/workbench/lessons/"+lesson),null,200);assertEquals(1,roster.get("total").asInt());assertEquals("UNKNOWN",roster.get("items").get(0).get("status").asString());
        for(long actor:List.of(2L,4L,9L))send(actor,get("/api/admin/teaching/workbench/lessons/"+lesson),null,403);
        mvc.perform(auth(1,post("/api/admin/teaching/lessons/"+lesson+"/correction")).contentType("application/json").content(json.writeValueAsString(new TeachingAdminCorrectionService.Correction(member,0,"UNKNOWN","ON_TIME","合成代点名",UUID.randomUUID().toString())))).andExpect(status().isNoContent());
        var records=send(1,get("/api/admin/teaching/workbench/records").param("from","2026-09-07").param("to","2026-10-06").param("sourceTeacherId",profile).param("delegated","true"),null,200);assertEquals(1,records.get("total").asInt());assertEquals(1,records.get("items").get(0).get("actor_id").asInt());assertTrue(records.get("items").get(0).get("delegated").asBoolean());
        send(3,post("/api/teaching/selection/claim"),new TeachingSelectionService.Claim("PUB-2"),200);
        send(1,post("/api/admin/teaching/student-claims/3/review"),new TeachingSelectionService.Review(true,"合成学生独立核验"),200);
        var own=send(3,get("/api/teaching/lessons/"+lesson).param("view","STUDENT"),null,200);assertEquals(1,own.get("entries").size());assertEquals("ON_TIME",own.get("entries").get(0).get("status").asString());
        send(2,get("/api/teaching/lessons/"+lesson).param("view","STUDENT"),null,404);
        int attendance=db.queryForObject("SELECT COUNT(*) FROM teaching_attendance",Integer.class);
        var approval=new TeachingIntakeService.Approval(4,"","合成独立任课身份核验",ZhongdeBellSchedule.FIRST_MONDAY,"08:30","10:05",ZhongdeBellSchedule.TERM,List.of(member),true);
        send(1,post("/api/admin/teaching/intake/"+candidate+"/publish"),approval,200);
        assertEquals(4,db.queryForObject("SELECT teacher_id FROM teaching_courses WHERE id=?",Integer.class,course));assertEquals(attendance,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance",Integer.class));assertEquals("ON_TIME",db.queryForObject("SELECT status FROM teaching_attendance WHERE lesson_id=? AND student_id=?",String.class,lesson,member));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_reviews",Integer.class));
        teacherRows=(List<Map<String,Object>>)analytics.teachers(1,filter,0).get("items");
        assertEquals("account:4",teacherRows.get(0).get("teacher_key"));assertEquals(5L,teacherRows.get(0).get("expected"));
        assertTrue(teaching.access(4).views().contains("TEACHER"));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_scopes WHERE admin_class_id=?",Integer.class,TeachingIntakeService.id(1,"class","1")));
        assertTrue(send(1,get("/api/admin/teaching/catalog/"+TeachingIntakeService.id(1,"source-course",ZhongdeBellSchedule.TERM+":PUB.01")).param("classId",TeachingIntakeService.id(1,"class","1")),null,200).get("arrangements").get(0).get("teacher_username").isNull());
    }
    @Test void suppliedBellScheduleAndPracticeRulesAreEnforced(){
        assertArrayEquals(new String[]{"08:30","10:05"},ZhongdeBellSchedule.times(1,2,false,false));
        assertArrayEquals(new String[]{"20:00","21:35"},ZhongdeBellSchedule.times(11,12,true,false));
        assertArrayEquals(new String[]{"18:20","21:25"},ZhongdeBellSchedule.times(9,12,true,true));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ZhongdeBellSchedule.times(11,12,false,false));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ZhongdeBellSchedule.times(9,10,false,true));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ZhongdeBellSchedule.times(1,13,true,false));
    }
    TeachingIntakeService.Approval approval(long teacher,List<String> students){return new TeachingIntakeService.Approval(teacher,"EMP-"+teacher,"合成核验记录",LocalDate.of(2026,9,7),"08:30","10:05","合成学期",students,true);}
    List<String> students(){return db.queryForList("SELECT student_id FROM teaching_intake_memberships WHERE status='active' ORDER BY student_id",String.class);}
    @Test void actualJwtHttpImportReviewPublicationAndOwnRoster()throws Exception {
        mvc.perform(post("/api/admin/teaching/intake").contentType("application/json").content(json.writeValueAsString(intake("active")))).andExpect(status().isUnauthorized());
        send(4,post("/api/admin/teaching/intake"),intake("active"),403);
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        assertEquals(2,students().size());assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_candidates",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE student_number LIKE 'SYN-%' AND user_id IS NOT NULL",Integer.class));
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),approval(4,students()),403);
        review(1,apply(4,"TEACHER",0),"APPROVE","合成审核",200);
        review(1,apply(5,"TEACHER",0),"APPROVE","同名但不同工号",200);
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),approval(4,students()),200);
        var lesson=teaching.lessons(4,"TEACHER",LocalDate.of(2026,10,16),LocalDate.of(2026,10,16)).get(0);
        var detail=send(4,get("/api/teaching/lessons/"+lesson.id()).param("view","TEACHER"),null,200);
        assertEquals(2,detail.get("entries").size());
        send(5,get("/api/teaching/lessons/"+lesson.id()).param("view","TEACHER"),null,403);
        send(9,get("/api/admin/teaching/intake/candidates"),null,403);
        send(4,get("/api/admin/teaching/intake/"+candidate()+"/members"),null,403);
        send(1,post("/api/admin/teaching/intake"),intake("transfer_out"),200);
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        assertEquals(1,students().size());
        assertEquals(1,send(4,get("/api/teaching/lessons/"+lesson.id()).param("view","TEACHER"),null,200).get("entries").size());
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE student_number LIKE 'SYN-%'",Integer.class));
    }
    @Test void pendingEnrollmentTimesAndConflictsCannotGrantRights()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        review(1,apply(4,"TEACHER",0),"APPROVE","合成审核",200);
        var a=approval(4,students());
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),new TeachingIntakeService.Approval(4,a.employeeNumber(),a.evidenceRef(),null,null,null,a.semester(),a.studentIds(),true),400);
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),new TeachingIntakeService.Approval(4,a.employeeNumber(),a.evidenceRef(),a.firstMonday(),a.startTime(),a.endTime(),a.semester(),a.studentIds(),false),400);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),a,200);
        var other=new TeachingIntakeService.Candidate("source-2",2,"合成课程二","SYN.02","同名教师",5,1,2,"6","模拟教室");
        send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(List.of(),List.of(other)),200);
        send(1,post("/api/admin/teaching/intake/"+TeachingIntakeService.id(1,"candidate","source-2")+"/publish"),a,409);
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_reviews",Integer.class));
    }

    @Test void oldWholeClassAndSelectedCoursePathsAlsoRespectActiveMembership()throws Exception {
        send(1,post("/api/admin/teaching/intake"),intake("transfer_out"),200);
        review(1,apply(4,"TEACHER",0),"APPROVE","合成审核",200);
        String clazz=TeachingIntakeService.id(1,"class","2");
        assertEquals(1,teaching.members(1,clazz).size());
        var course=new TeachingService.CourseInput(UUID.randomUUID().toString(),clazz,4L,"旧入口合成课程","合成学期",LocalDate.of(2026,9,7),5,"12:00","13:00",List.of(1),"模拟教室");
        send(1,post("/api/admin/teaching/courses"),course,200);
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_course_members WHERE course_id=?",Integer.class,course.id()));
        String inactive=db.queryForObject("SELECT student_id FROM teaching_intake_memberships WHERE status='transfer_out'",String.class);
        var selected=new TeachingService.CourseInput(UUID.randomUUID().toString(),clazz,4L,"选课入口合成课程","合成学期",LocalDate.of(2026,9,7),5,"14:00","15:00",List.of(1),"模拟教室");
        send(1,post("/api/admin/teaching/courses/roster"),new TeachingService.RosterCourseInput(selected,"合成名单",List.of(inactive)),400);
    }

    @Test void duplicateImportRollsBackAndSameNameCannotReuseAnotherEmployeeNumber()throws Exception {
        var input=intake("active");
        send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(List.of(input.students().get(0),input.students().get(0)),input.candidates()),400);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_memberships",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE student_number LIKE 'SYN-%'",Integer.class));
        send(1,post("/api/admin/teaching/intake"),input,200);
        review(1,apply(4,"TEACHER",0),"APPROVE","合成审核",200);review(1,apply(5,"TEACHER",0),"APPROVE","同名身份分别审核",200);
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),approval(4,students()),200);
        var second=new TeachingIntakeService.Candidate("same-name",2,"另一合成课程","SYN.03","同名教师",5,3,4,"6","模拟教室");
        send(1,post("/api/admin/teaching/intake"),new TeachingIntakeService.Intake(List.of(),List.of(second)),200);
        var collision=new TeachingIntakeService.Approval(5,"EMP-4","合成核验",LocalDate.of(2026,9,7),"12:00","13:00","合成学期",students(),true);
        send(1,post("/api/admin/teaching/intake/"+TeachingIntakeService.id(1,"candidate","same-name")+"/publish"),collision,409);
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM teaching_verified_staff",Integer.class));
        assertTrue(teaching.access(5).views().isEmpty());
    }

    @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="ZHONGDE_PRIVATE_INTAKE",matches="true")
    void privateOriginalsEnterIsolatedApplicationDatabase()throws Exception {
        var payload=json.readValue(Files.readString(Path.of("../.local/private/application-intake.json")),TeachingIntakeService.Intake.class);
        send(1,post("/api/admin/teaching/intake"),payload,200);send(1,post("/api/admin/teaching/intake"),payload,200);
        assertEquals(124,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_memberships",Integer.class));
        assertEquals(123,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_memberships WHERE status='active'",Integer.class));
        assertEquals(170,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_candidates WHERE status='PENDING'",Integer.class));
        assertEquals(39,db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates WHERE kind='TEACHER' AND status='UNCLAIMED'",Integer.class));
        assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidate_scopes WHERE status='PENDING'",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_intake_reviews",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_verified_staff",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM teaching_courses",Integer.class));
        send(4,get("/api/admin/teaching/intake/candidates"),null,403);
        assertTrue(teaching.access(4).views().isEmpty());
        db.execute("SHUTDOWN");Files.setPosixFilePermissions(Path.of(privateDatabase+".mv.db"),java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        Files.writeString(Path.of("../.local/private/runtime/receipt.json"),json.writeValueAsString(Map.of("database",privateDatabase,"students",124,"active",123,"pending",170,"published",0,"credentialsCreated",false)));
    }

    @Test @Timeout(900) @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="ZHONGDE_PREVIEW",matches="true")
    void syntheticLoopbackPreview()throws Exception {
        if(System.getenv("ZHONGDE_PRIVATE_INTAKE")!=null)throw new IllegalStateException("Preview cannot use private data");
        send(1,post("/api/admin/teaching/intake"),intake("active"),200);
        review(1,apply(4,"TEACHER",0),"APPROVE","合成审核",200);review(1,apply(5,"TEACHER",0),"APPROVE","合成审核",200);
        send(1,post("/api/admin/teaching/intake/"+candidate()+"/publish"),new TeachingIntakeService.Approval(4,"EMP-4","合成核验",LocalDate.of(2026,9,7),"08:30","10:05","合成学期",students(),true),200);
        var stop=new java.util.concurrent.CountDownLatch(1);
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",5188),0);
        server.createContext("/",exchange->{
            try {
                String path=exchange.getRequestURI().getPath();byte[] bytes;int statusCode=200;
                if(path.equals("/qa/stop")){bytes="{}".getBytes();stop.countDown();}
                else if(path.equals("/qa/session")){
                    long actor=Long.parseLong(exchange.getRequestURI().getQuery().replace("actor=",""));
                    if(!List.of(1L,4L,5L,6L,7L,9L).contains(actor))throw new IllegalArgumentException();
                    tokens.put(actor,jwt.generateToken(user(actor),"identity-"+actor));
                    bytes=json.writeValueAsBytes(Map.of("token",tokens.get(actor),"user",user(actor)));
                }else if(path.equals("/api/auth/me")){
                    String bearer=exchange.getRequestHeaders().getFirst("Authorization");long actor=tokens.entrySet().stream().filter(e->("Bearer "+e.getValue()).equals(bearer)).map(Map.Entry::getKey).findFirst().orElseThrow();bytes=json.writeValueAsBytes(user(actor));
                } else {
                    var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(exchange.getRequestMethod()),exchange.getRequestURI());
                    exchange.getRequestHeaders().forEach((key,values)->request.header(key,values.toArray()));
                    request.content(exchange.getRequestBody().readNBytes(100001));
                    var response=mvc.perform(request).andReturn().getResponse();statusCode=response.getStatus();bytes=response.getContentAsByteArray();
                    for(String header:response.getHeaderNames())if(!header.equalsIgnoreCase("Content-Length"))exchange.getResponseHeaders().set(header,response.getHeader(header));
                }
                exchange.getResponseHeaders().set("Content-Type","application/json");exchange.getResponseHeaders().set("Cache-Control","no-store");exchange.sendResponseHeaders(statusCode,bytes.length);exchange.getResponseBody().write(bytes);
            }catch(Exception e){exchange.sendResponseHeaders(500,0);}finally{exchange.close();}
        });
        server.start();System.out.println("SYNTHETIC_LOOPBACK_READY 127.0.0.1:5188; no private dataset or persistent credentials");
        try{stop.await(12,java.util.concurrent.TimeUnit.MINUTES);}finally{server.stop(0);}
    }
}
