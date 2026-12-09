package com.campusai.controller;

import com.campusai.ai.client.ChatStreamingSupport;
import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.security.*;
import com.campusai.teaching.*;
import com.campusai.user.entity.User;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Synthetic H2 data, real authorization/approval/query services and signed JWT/SSE.
 * The model is a controlled planner stub: this suite does not claim live model accuracy. */
@Timeout(30)
class AttendanceLeaveRatioStreamIntegrationTest {
 AttendanceAnswerServiceTest fixture;TeachingAnalyticsHttpTest f;
 ChatStreamingSupport streams;MockMvc mvc;Map<Long,String> tokens=new HashMap<>();
 String course,lesson;
 @BeforeEach void setup()throws Exception{
  fixture=new AttendanceAnswerServiceTest();fixture.setup();f=fixture.f;
  course=UUID.randomUUID().toString();
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(
      course,f.classA,2L,"合成比例联调课","合成学期",LocalDate.of(2026,9,7),3,"08:30","10:05",
      List.of(5,6,7,8,9),"合成教室"),"合成甲班",List.of(f.own)));
  lesson=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at DESC LIMIT 1",String.class,course);
  var corrections=f.context.getBean(AttendanceCorrectionService.class);String requestId=UUID.randomUUID().toString();
  corrections.request(4,lesson,new AttendanceCorrectionService.Request(requestId,0,"EXCUSED","合成端到端病假","LEAVE","SICK"),LeaveEvidenceFixtures.files());
  var preview=corrections.reviewPreview(6,lesson,"COUNSELOR",requestId);
  corrections.review(6,lesson,requestId,new AttendanceCorrectionService.Review(preview.lessonRevision(),true,"合成同意","COUNSELOR"));
  byte[] key=new byte[64];new java.security.SecureRandom().nextBytes(key);
  var jwt=new JwtService(Base64.getEncoder().encodeToString(key),120000);
  var sessions=mock(AuthSessionService.class);
  for(long actor:List.of(2L,3L,4L,5L,6L,7L,8L)){
   User user=fixture.users.findById(actor);user.setUsername("synthetic-ratio-"+actor);
   String sid="synthetic-ratio-"+actor;tokens.put(actor,jwt.generateToken(user,sid));
   when(sessions.active(sid,actor,user.getRole())).thenReturn(true);
  }
  streams=new ChatStreamingSupport(f.json,sessions,2,5000,50);
  mvc=MockMvcBuilders.standaloneSetup(new AttendanceAnswerController(fixture.service,streams))
      .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ApiBoundaryFilter("http://localhost:5173"))
      .addInterceptors(new JwtInterceptor(jwt,sessions)).build();
  plan(1,5,"GTE");
 }
 @AfterEach void close()throws Exception{if(streams!=null)streams.close();if(fixture!=null)fixture.close();}
 void plan(int numerator,int denominator,String comparison){
  fixture.interpretation.clear();fixture.interpretation.putAll(Map.of(
      "domain","ATTENDANCE","view","AUTO","className","","student","","teacher","",
      "course","合成比例联调课","grouping","STUDENTS","metric","EXCUSED","records","LEAVE_HOURS_REPORT","leaveType","SICK"));
  fixture.interpretation.put("requestState","ALL");
  var threshold=new LinkedHashMap<String,Object>();threshold.put("minimumHours",null);threshold.putAll(Map.of("ratioNumerator",numerator,"ratioDenominator",denominator,"comparison",comparison,"either",false));
  fixture.interpretation.put("hourCriteria",threshold);
  fixture.interpretation.put("time",Map.of("mode","CURRENT"));
  fixture.interpretation.put("options",Map.of("metrics",List.of("EXCUSED"),"ranked",false,"ascending",false,"limit",20,"countPeople",false));
 }
 String stream(long actor,Object request)throws Exception{
  var result=mvc.perform(post("/api/teaching/attendance/ask/stream").header("Authorization","Bearer "+tokens.get(actor))
      .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM).content(f.json.writeValueAsBytes(request)))
      .andExpect(request().asyncStarted()).andReturn();result.getAsyncResult(10000);
  mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store, no-transform"))
      .andExpect(header().string("X-Accel-Buffering","no"));
  return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
 }
 JsonNode done(String body){
  assertFalse(body.contains("event: error"),body);assertEquals(1,body.split("event: done",-1).length-1,body);
  String payload=body.substring(body.indexOf("event: done\ndata: ")+"event: done\ndata: ".length()).split("\n",2)[0];
  return f.json.readTree(payload);
 }
 @Test void modelPlansReachRealApprovedDataForAllFourRolesAndStreamTheVerifiedAnswer()throws Exception{
  String question="不是旷课，是因身体不舒服获准缺席占这门课五分之一的，有谁？";
  for(long actor:List.of(4L,2L,6L,7L)){
   String body=stream(actor,Map.of("question",question));JsonNode answer=done(body);
   assertTrue(body.indexOf("event: delta")>=0&&body.indexOf("event: delta")<body.indexOf("event: done"));
   assertEquals("LEAVE_HOURS_REPORT",answer.path("facts").path("type").asString());
   assertEquals("EXCUSED",answer.path("query").path("metric").asString());
   assertEquals("合成学期",answer.path("facts").path("semester").asString());
   assertEquals(1,answer.path("facts").path("report").path("total").asInt());
   JsonNode person=answer.path("facts").path("report").path("items").get(0);
   assertEquals(2,person.path("hours").asInt());assertEquals(10,person.path("courses").get(0).path("scheduledHours").asInt());
   assertFalse(answer.path("facts").path("denominatorComplete").asBoolean());
   assertFalse(answer.path("answer").asString().contains("提交请假"));
  }
  assertEquals(4,fixture.payloads.size());
  for(String payload:fixture.payloads){assertTrue(payload.contains(question));assertFalse(payload.contains(f.own));assertFalse(payload.contains("合成甲\""));assertFalse(payload.contains("DATABASE_FACTS"));}
 }
 @Test void continuousQuestionKeepsObjectsAndPeriodWithoutExposingStoredNamesToPlanner()throws Exception{
  JsonNode first=done(stream(7,Map.of("question","生病耽误了这门课两成的同学帮我找一下")));
  plan(1,6,"GT");fixture.interpretation.put("course","$PREVIOUS");fixture.interpretation.put("time",Map.of("mode","INHERIT"));
  var request=new LinkedHashMap<String,Object>();request.put("question","门槛换成六分之一，严格大于，别的照旧");
  request.put("previous",first.get("query"));request.put("previousPeriod",Map.of("from",first.path("facts").path("from").asString(),"to",first.path("facts").path("to").asString(),"semester",first.path("facts").path("semester").asString()));
  JsonNode second=done(stream(7,request));assertEquals("合成比例联调课",second.path("query").path("course").asString());
  assertEquals(6,second.path("query").path("absenceCriteria").path("courseDenominator").asInt());
  assertFalse(second.path("query").path("absenceCriteria").path("inclusiveRatio").asBoolean());
  assertEquals(first.path("facts").path("from"),second.path("facts").path("from"));
  var payload=f.json.readTree(fixture.payloads.get(fixture.payloads.size()-1));
  assertEquals("$PREVIOUS",payload.path("previous").path("course").asString());assertTrue(payload.has("previousPeriod"));
  assertFalse(payload.toString().contains("合成比例联调课"));
 }
 @Test void plannerCannotExpandStudentGrantsAndUnrelatedQuestionsDoNotRequireBinding()throws Exception{
  fixture.interpretation.put("view","SECRETARY");
  String forbidden=stream(4,Map.of("question","按我刚才说的范围继续"));
  assertTrue(forbidden.contains("event: error"));assertTrue(forbidden.contains("403"));assertFalse(forbidden.contains("event: delta"));
  fixture.interpretation.clear();fixture.interpretation.put("domain","OTHER");
  JsonNode other=done(stream(8,Map.of("question","写一句鼓励今天努力的自己的话")));
  assertEquals("not_applicable",other.path("mode").asString());assertEquals(0,other.path("facts").size());
 }
 @Test void invalidPlannerFieldsCannotProduceAConfidentButDifferentSummary()throws Exception{
  fixture.interpretation.put("sql","SELECT * FROM users");
  String body=stream(7,Map.of("question","请假5分之一有没有"));
  assertTrue(body.contains("event: error"));assertFalse(body.contains("event: done"));assertFalse(body.contains("event: delta"));
  assertFalse(body.contains("提交请假"));assertFalse(body.contains("SELECT *"));
 }
}
