package com.campusai.controller;

import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.mapper.UserMapper;
import com.campusai.security.*;
import com.campusai.service.UserService;
import com.campusai.service.impl.AuthServiceImpl;
import com.campusai.teaching.TeachingActivationService;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.security.SecureRandom;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Real BCrypt, transactions and sessions, with disposable synthetic identities only. */
@Timeout(30)
class StaffTemporaryLoginHttpTest {
 final TeachingActivationHttpTest f=new TeachingActivationHttpTest();
 MockMvc mvc;AuthController controller;AuthSessionService sessions;JwtService jwt;LoginThrottle throttle;
 @BeforeEach void setup()throws Exception{
  f.setup();
  f.db.execute("CREATE TABLE auth_sessions(id VARCHAR(36) PRIMARY KEY,user_id BIGINT,refresh_hash VARCHAR(64) UNIQUE,expires_at TIMESTAMP,revoked_at TIMESTAMP NULL)");
  var users=mock(UserMapper.class);
  when(users.findById(anyLong())).thenAnswer(call->lookup("id",call.getArgument(0)));
  when(users.findByUsername(anyString())).thenAnswer(call->lookup("username",call.getArgument(0)));
  byte[] secret=new byte[64];new SecureRandom().nextBytes(secret);jwt=new JwtService(Base64.getEncoder().encodeToString(secret),60000);
  f.context.registerBean(AuthSessionService.class,()->new AuthSessionService(f.db,users,jwt,1));sessions=f.context.getBean(AuthSessionService.class);
  var userService=mock(UserService.class);when(userService.getById(anyLong())).thenAnswer(call->users.findById(call.getArgument(0)));
  throttle=mock(LoginThrottle.class);
  controller=new AuthController(new AuthServiceImpl(users,f.passwords),userService,jwt,sessions,new AuthCookieFactory(false,1),throttle,mock(AccountRecoveryService.class),mock(PasswordResetDispatcher.class));
  ReflectionTestUtils.setField(controller,"staffActivation",f.activation);
  ReflectionTestUtils.setField(controller,"teaching",f.teaching);
  build();
 }
 void build(){mvc=MockMvcBuilders.standaloneSetup(controller,new Access(f)).setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ApiBoundaryFilter("http://localhost:5173")).addMappedInterceptors(new String[]{"/api/teaching/**","/api/auth/me"},new JwtInterceptor(jwt,sessions)).build();}
 User lookup(String field,Object value){
  var rows=f.db.query("SELECT * FROM users WHERE "+field+"=?",(rs,n)->{var user=new User();user.setId(rs.getLong("id"));user.setUsername(rs.getString("username"));user.setNickname(rs.getString("nickname"));user.setSchoolId(rs.getLong("school_id"));user.setRole(rs.getString("role"));user.setStatus(rs.getInt("status"));user.setPasswordHash(rs.getString("password_hash"));return user;},value);
  return rows.size()==1?rows.get(0):null;
 }
 @AfterEach void close()throws Exception{f.close();}
 MvcResult login(String username,String password,String type,int status)throws Exception{
  var result=mvc.perform(post("/api/auth/login").header("Origin","http://localhost:5173").contentType("application/json").content(f.json.writeValueAsString(Map.of("username",username,"password",password,"identifierType",type)))).andReturn();
  assertEquals(status,result.getResponse().getStatus(),()->String.valueOf(result.getResolvedException()));return result;
 }
 JsonNode data(MvcResult response)throws Exception{return f.json.readTree(response.getResponse().getContentAsString());}
 void noSessions(){assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));}
 @RestController static class Access{
  final TeachingActivationHttpTest f;Access(TeachingActivationHttpTest f){this.f=f;}
  @GetMapping("/api/teaching/access") public Object get(@RequestAttribute("currentUserId")long actor){return f.teaching.access(actor);}
 }

 @Test void temporaryLoginCanOnlyOpenPasswordSetupAndCannotRefreshOrReadPrivateData()throws Exception{
  long user=f.provision();String code=f.issue(user,0);var response=login(f.selection.username(),code,"USERNAME",202);var data=data(response);
  assertEquals(Set.of("requiresPasswordSetup","username","expiresAt","serverNow"),f.json.convertValue(data,Map.class).keySet());assertTrue(data.path("requiresPasswordSetup").asBoolean());
  assertEquals("no-store",response.getResponse().getHeader("Cache-Control"));assertTrue(response.getResponse().getHeader("Set-Cookie").contains("Max-Age=0"));noSessions();
  assertEquals(0,f.db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));
  assertEquals(401,mvc.perform(get("/api/teaching/access").header("Authorization","Bearer "+code)).andReturn().getResponse().getStatus());
  assertEquals(401,mvc.perform(post("/api/auth/refresh").header("Origin","http://localhost:5173").cookie(new jakarta.servlet.http.Cookie("campus_refresh",code))).andReturn().getResponse().getStatus());noSessions();
  verify(throttle).checkRecoveryPerSource(eq("staff-temporary:"+f.selection.username()),any());
 }
 @Test void setupMustChangeTheTemporaryCredentialAndOnlyThenAllowsNormalLogin()throws Exception{
  long user=f.provision();String code=f.issue(user,0);login(f.selection.username(),code,"USERNAME",202);
  f.failure(400,()->f.activation.activate(new TeachingActivationService.Activation(code,code,true,PrivacyPolicyVersion.CURRENT)));noSessions();
  f.activation.activate(f.body(code));login(f.selection.username(),code,"USERNAME",401);var response=login(f.selection.username(),"synthetic-own-password","USERNAME",200);String access=data(response).path("token").asText();
  assertFalse(access.isBlank());assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM auth_sessions WHERE user_id=?",Integer.class,user));assertTrue(response.getResponse().getHeader("Set-Cookie").contains("HttpOnly"));
  assertEquals(f.json.valueToTree(f.teaching.access(user)), data(response).path("teachingAccess"));
  var privateResponse=mvc.perform(get("/api/teaching/access").header("Authorization","Bearer "+access)).andReturn();assertEquals(200,privateResponse.getResponse().getStatus());assertTrue(data(privateResponse).path("views").toString().contains("TEACHER"));assertFalse(data(privateResponse).path("views").toString().contains("ADMIN"));
  assertEquals(2,f.db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,user));assertEquals(f.lessonsBefore,f.db.queryForList("SELECT id FROM teaching_lessons ORDER BY id",String.class));assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance WHERE status='ON_TIME'",Integer.class));
 }
 @Test void wrongNamePublicIdentifiersAndDisabledFeatureNeverBypassNormalAuthentication()throws Exception{
  long user=f.provision();String code=f.issue(user,0);
  login("anotherperson",code,"USERNAME",401);login(f.selection.username(),"default123","USERNAME",401);login(f.selection.username(),code,"EMPLOYEE",401);login(f.selection.username(),code,"STUDENT",401);noSessions();
  ReflectionTestUtils.setField(controller,"staffActivation",new TeachingActivationService(f.db,f.json,f.passwords,f.identities,f.intake,false,f.clock));login(f.selection.username(),code,"USERNAME",401);noSessions();
  assertTrue(data(login("activation3","synthetic-old-password","USERNAME",200)).has("token"));
 }
 @Test void unavailableTeachingAccessDoesNotPreventNormalLogin() throws Exception {
  var unavailable = mock(com.campusai.teaching.TeachingService.class);
  when(unavailable.access(3L)).thenThrow(new org.springframework.dao.TransientDataAccessResourceException("synthetic timeout"));
  ReflectionTestUtils.setField(controller, "teaching", unavailable);
  var result = data(login("activation3", "synthetic-old-password", "USERNAME", 200));
  assertTrue(result.hasNonNull("token"));
  assertFalse(result.hasNonNull("teachingAccess"));
 }
 @Test void rotationRevocationAndExpiryRejectTheOldCredentialWithTheSameGenericLoginError()throws Exception{
  long user=f.provision();String first=f.issue(user,0),second=f.issue(user,1);var invalid=data(login(f.selection.username(),first,"USERNAME",401));
  f.activation.revoke(1,user,new TeachingActivationService.Revoke(2,"synthetic revocation"));assertEquals(invalid.path("message"),data(login(f.selection.username(),second,"USERNAME",401)).path("message"));
  String third=f.issue(user,3);f.now.set(f.now.get().atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate().plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant());assertEquals(invalid.path("message"),data(login(f.selection.username(),third,"USERNAME",401)).path("message"));noSessions();
 }
 @Test void changedScopeOrRemovedReviewerCannotCreateEvenAPasswordSetupResponse()throws Exception{
  long user=f.provision();String code=f.issue(user,0);f.db.update("UPDATE teaching_courses SET room='合成新教室' WHERE id=?",f.courses.get(0));login(f.selection.username(),code,"USERNAME",401);
  f.db.update("UPDATE teaching_courses SET room='合成教室' WHERE id=?",f.courses.get(0));f.db.update("UPDATE users SET status=0 WHERE id=1");login(f.selection.username(),code,"USERNAME",401);noSessions();
 }
 @Test void differentRecipientsHaveIndependentCredentialsAndCannotSwapThem()throws Exception{
  long teacher=f.provision();String teacherCode=f.issue(teacher,0);var choice=f.counselorSelection();String scope=(String)f.activation.preview(1,choice).get("scopeHash");long counselor=((Number)f.activation.provision(1,new TeachingActivationService.Provision(choice,scope,UUID.randomUUID().toString())).get("userId")).longValue();
  String counselorCode=(String)f.activation.issue(1,counselor,new TeachingActivationService.Issue(scope,0,true,"synthetic reviewed identity")).get("code");assertNotEquals(teacherCode,counselorCode);
  login(choice.username(),teacherCode,"USERNAME",401);login(f.selection.username(),counselorCode,"USERNAME",401);login(choice.username(),counselorCode,"USERNAME",202);noSessions();
  f.activation.activate(f.body(counselorCode));login(choice.username(),"synthetic-own-password","USERNAME",200);assertEquals(4,f.db.queryForObject("SELECT COUNT(*) FROM teaching_grants WHERE user_id=? AND view_role='COUNSELOR'",Integer.class,counselor));assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_courses WHERE teacher_id=?",Integer.class,counselor));
 }
 @Test void realMysqlRateLimitStopsTheSixthTemporaryLoginAndNeverCreatesASession()throws Exception{
  Assumptions.assumeTrue("true".equals(System.getenv("ZHONGDE_MYSQL")),"Native MySQL verifies existing INSERT/INTERVAL throttle syntax");
  f.db.execute("CREATE TABLE auth_login_attempts(bucket_key VARCHAR(64) PRIMARY KEY,window_start TIMESTAMP,attempts INT)");
  var actual=new LoginThrottle(f.db);ReflectionTestUtils.setField(controller,"throttle",actual);long user=f.provision();String code=f.issue(user,0);
  for(int n=0;n<5;n++)login(f.selection.username(),code,"USERNAME",202);login(f.selection.username(),code,"USERNAME",429);noSessions();
  assertEquals(0,f.db.queryForObject("SELECT status FROM users WHERE id=?",Integer.class,user));
 }
}
