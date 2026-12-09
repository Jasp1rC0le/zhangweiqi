package com.campusai.controller;

import com.campusai.ai.model.*;
import com.campusai.teaching.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real scoped reads from synthetic records; the model is a controlled structured-plan stub. */
@Timeout(30)
class AttendanceModelPlanningTest {
 AttendanceLeaveHoursTest h;AttendanceAnswerServiceTest f;Map<String,Object> plan;
 @BeforeEach void setup()throws Exception{
  h=new AttendanceLeaveHoursTest();h.setup();f=h.fixture;h.approve(h.lesson,h.submit(h.lesson,"SICK"));
  plan=new LinkedHashMap<>();
  doAnswer(call->{List<AiChatMessage> messages=call.getArgument(0);f.payloads.add(messages.get(1).content());return f.result(f.f.json.writeValueAsString(f.canonicalPlan(plan)));}).when(f.model).chatStructured(anyList(),any());
 }
 @AfterEach void close()throws Exception{h.close();}
 void query(String metric,String records,String grouping){
  plan.clear();plan.putAll(Map.of("domain","ATTENDANCE","view","AUTO","className","","student","","teacher","","course","","grouping",grouping,"metric",metric,"records",records,"leaveType","ALL"));
  plan.put("time",Map.of("mode","CURRENT"));
 }
 AttendanceAnswerService.Response ask(long actor,String text){return h.ask(actor,text,null);}
 @Test void negationAndUnlistedParaphraseAreExecutedExactlyAsTheModelPlan(){
  query("EXCUSED","LEAVE_HOURS_REPORT","STUDENTS");plan.put("hourCriteria",Map.of("ratioNumerator",20,"ratioDenominator",100,"comparison","GTE"));
  for(String text:List.of("不是旷课，是请假占课时五分之一的","有谁因为身体不舒服获准没在课堂，累计占两成")){
   var answer=ask(7,text);assertEquals("EXCUSED",answer.query().metric());assertEquals(1,h.report(answer).total());assertEquals(1,answer.query().absenceCriteria().courseNumerator());assertEquals(5,answer.query().absenceCriteria().courseDenominator());
   assertTrue(f.payloads.get(f.payloads.size()-1).contains(text));assertFalse(answer.answer().contains("旷课"));
  }
 }
 @Test void semanticSortingAndTopNRemainAvailableToTheNextTurn(){
  query("ABSENT","ATTENDANCE","STUDENTS");
  plan.put("options",Map.of("metrics",List.of("ABSENT"),"ranked",true,"ascending",true,"limit",2,"countPeople",false));
  var first=ask(7,"把没在教室的次数最少的两位先列出来");
  assertTrue(first.query().options().ascending());assertEquals(2,first.query().options().limit());
  assertEquals(2,((List<?>)first.facts().get("rows")).size());
  plan.put("className","合成甲班");plan.put("time",Map.of("mode","INHERIT"));
  var period=new AttendanceAnswerService.Period(LocalDate.parse((String)first.facts().get("from")),LocalDate.parse((String)first.facts().get("to")),(String)first.facts().get("semester"));
  var next=f.service.ask(7,new AttendanceAnswerService.Request("就按刚才的顺序，换成甲班",null,null,first.query(),null,"READ",null,period),null);
  assertEquals(first.query().options(),next.query().options());assertEquals("合成甲班",next.query().className());
  var payload=f.f.json.readTree(f.payloads.get(f.payloads.size()-1));assertEquals(2,payload.path("previous").path("options").path("limit").asInt());
 }
 @Test void semanticParallelMetricsAndDistinctPeopleUseServerAggregates(){
  query("LATE","ATTENDANCE","CLASSES");plan.put("options",Map.of("metrics",List.of("ABSENT","LATE"),"ranked",true,"ascending",false,"limit",3,"countPeople",true));
  var answer=ask(7,"每班把没来和来晚的同学分开数，重复同学别重复算，晚来的多的放前面");
  assertEquals(List.of("ABSENT","LATE"),answer.facts().get("metrics"));assertEquals("人数（去重）",answer.facts().get("unit"));
  assertTrue(answer.query().options().countPeople());assertEquals("CLASSES",answer.query().grouping());
 }
 @Test void noKeywordHoursQuestionUsesApprovedHoursWithoutAbsenceTotals(){
  query("EXCUSED","LEAVE_HOURS_REPORT","SUMMARY");plan.put("leaveType","SICK");
  var answer=ask(4,"身体不舒服获准离开课堂的时间合起来有多长");
  assertEquals(2,h.report(answer).items().get(0).hours());assertFalse(answer.facts().containsKey("absenceHours"));assertFalse(answer.answer().contains("缺勤"));
 }
 @Test void currentTermAndExplicitNewDatesAreChosenByThePlanNotOldConversationDates(){
  query("EXCUSED","LEAVE_HOURS_REPORT","STUDENTS");plan.put("hourCriteria",Map.of("ratioNumerator",1,"ratioDenominator",5,"comparison","GTE"));
  var oldQuery=new AttendanceAnswerService.Query("SECRETARY","","","","","STUDENTS","EXCUSED");
  var oldPeriod=new AttendanceAnswerService.Period(LocalDate.of(2026,11,2),LocalDate.of(2026,11,8),"");
  var current=f.service.ask(7,new AttendanceAnswerService.Request("请假五分之一有没有",null,null,oldQuery,null,"READ",null,oldPeriod),null);
  assertEquals("合成学期",current.facts().get("semester"));assertNotEquals(oldPeriod.from().toString(),current.facts().get("from"));
  plan.put("time",Map.of("mode","RANGE","from","2026-11-04","to","2026-11-04"));
  var day=ask(7,"就看今天获准离开课堂的比例");assertEquals("2026-11-04",day.facts().get("from"));assertEquals(10,h.report(day).items().get(0).courses().get(0).scheduledHours());
 }
 @Test void uncertainPrivateFollowupCannotBecomePublicFallback(){
  plan.put("domain","OTHER");
  var previous=new AttendanceAnswerService.Query("SECRETARY","合成甲班","合成甲","合成用户2","合成请假比例课程","STUDENTS","ABSENT");
  var request=new AttendanceAnswerService.Request("他们的那个呢",null,null,previous);
  assertEquals("clarification",f.service.ask(7,request,null).mode());
  plan.put("newTopic",true);var other=f.service.ask(7,new AttendanceAnswerService.Request("换个话题，写一句鼓励的话",null,null,previous),null);
  assertEquals("not_applicable",other.mode());assertEquals("",other.answer());assertNull(other.query());assertTrue(other.facts().isEmpty());
  assertTrue(f.payloads.stream().noneMatch(p->p.contains("合成甲")||p.contains("合成用户2")));
 }
 @Test void contradictoryOrUnsafePlansFailBeforeReturningFacts(){
  query("ABSENT","ATTENDANCE","STUDENTS");plan.put("options",Map.of("metrics",List.of("EXCUSED")));
  assertEquals(502,assertThrows(ResponseStatusException.class,()->ask(7,"随便查查")).getStatusCode().value());
  query("EXCUSED","DIRECTORY","STUDENTS");plan.put("hourCriteria",Map.of("ratioNumerator",1,"ratioDenominator",5));
  assertEquals(502,assertThrows(ResponseStatusException.class,()->ask(7,"随便查查")).getStatusCode().value());
  query("EXCUSED","LEAVE_HOURS_REPORT","TEACHERS");assertEquals("clarification",ask(7,"按老师排占比").mode());
  query("ABSENT","ATTENDANCE","SUMMARY");plan.put("time",Map.of("mode","RANGE","from","+999999999-01-01","to","+999999999-01-02"));
  assertEquals(502,assertThrows(ResponseStatusException.class,()->ask(7,"随便查查")).getStatusCode().value());
 }
 @Test void fixedStatisticsScopeCannotBeWidenedByTheModel(){
  query("EXCUSED","LEAVE_HOURS_REPORT","STUDENTS");
  var day=LocalDate.of(2026,11,4);var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",day,day,f.f.classA,h.lesson,f.f.own,"account:2");
  var answer=f.service.ask(7,new AttendanceAnswerService.Request("所有人都给我看一下",null,null,null,null,"READ",scope),null);
  assertEquals(day.toString(),answer.facts().get("from"));assertEquals(1,h.report(answer).total());assertEquals(f.f.own,h.report(answer).items().get(0).studentId());
  plan.put("time",Map.of("mode","RANGE","from","2026-01-01","to","2026-12-31"));
  assertEquals(400,assertThrows(ResponseStatusException.class,()->f.service.ask(7,new AttendanceAnswerService.Request("全部时间",null,null,null,null,"READ",scope),null)).getStatusCode().value());
 }
 @Test void detailHandoffKeepsANonUnitRatioLongTermAndEveryResolvedSubject(){
  String past=f.f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at LIMIT 1",String.class,h.course);
  var original=f.f.now.get();var start=f.f.db.queryForObject("SELECT starts_at FROM teaching_lessons WHERE id=?",java.sql.Timestamp.class,past).toInstant();
  f.f.now.set(start.plusSeconds(1800));h.approve(past,h.submit(past,"SICK"));f.f.now.set(original);
  query("EXCUSED","LEAVE_HOURS_REPORT","STUDENTS");
  plan.put("className","合成甲班");plan.put("student","合成甲");plan.put("teacher","合成用户2");plan.put("course","合成请假比例课程");plan.put("leaveType","SICK");
  plan.put("hourCriteria",Map.of("ratioNumerator",2,"ratioDenominator",5,"comparison","GTE"));plan.put("time",Map.of("mode","REQUEST"));
  var from=LocalDate.of(2026,9,7);var to=LocalDate.of(2026,11,15);
  var first=f.service.ask(7,new AttendanceAnswerService.Request("按这些条件查看",from,to,null,"合成学期"),null);assertEquals(1,h.report(first).total());
  for(String field:List.of("className","student","teacher","course"))plan.put(field,"$PREVIOUS");
  plan.put("grouping","LESSONS");plan.put("time",Map.of("mode","INHERIT"));
  var detail=f.service.ask(7,new AttendanceAnswerService.Request("那请假明细呢",from,to,first.query(),"合成学期","READ",null,new AttendanceAnswerService.Period(from,to,"合成学期")),null);
  assertEquals(first.query().absenceCriteria(),detail.query().absenceCriteria());assertEquals(2,detail.query().absenceCriteria().courseNumerator());
  assertEquals(first.facts().get("filters"),detail.facts().get("filters"));assertEquals(from.toString(),detail.facts().get("from"));assertEquals(to.toString(),detail.facts().get("to"));
  var records=(AttendanceRegisterService.HourRecords)detail.facts().get("hourRecords");assertEquals(2,records.total());assertEquals(4,records.items().stream().mapToInt(AttendanceRegisterService.HourRecord::hours).sum());
  var context=f.f.json.readTree(f.payloads.get(f.payloads.size()-1)).path("previous");assertFalse(context.has("absenceCriteria"));assertFalse(context.has("countPeople"));assertEquals(2,context.path("hourCriteria").path("ratioNumerator").asInt());
 }
 @Test void pinnedCourseIsKeptWhenAPlannedFollowupSwitchesFromHoursToOrdinaryAttendance(){
  f.f.set(h.lesson,f.f.own,"LATE");f.f.set(f.f.lesson,f.f.own,"LATE");f.f.set(f.f.lesson,f.f.unregistered,"LATE");
  query("LATE","ATTENDANCE","SUMMARY");
  var from=LocalDate.of(2026,9,7);var to=LocalDate.of(2026,11,15);
  var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,f.f.classA,null,null,null,"合成学期",h.course);
  var answer=f.service.ask(7,new AttendanceAnswerService.Request("那迟到呢",null,null,null,null,"READ",scope),null);
  var summary=(Map<?,?>)answer.facts().get("summary");assertEquals(1L,summary.get("late"));assertEquals(5L,summary.get("expected"));
  query("LATE","ATTENDANCE","STUDENTS");
  var people=f.service.ask(7,new AttendanceAnswerService.Request("把这些同学列出来",null,null,null,null,"READ",scope),null);
  var rows=(List<?>)people.facts().get("rows");assertEquals(1,rows.size());assertEquals("合成甲",((Map<?,?>)rows.get(0)).get("label"));assertEquals(1L,((Map<?,?>)rows.get(0)).get("late"));
 }
 @Test void pinnedCourseMustExistInsideTheCurrentActorsAuthorizedCatalog(){
  query("LATE","ATTENDANCE","SUMMARY");var from=LocalDate.of(2026,11,2);var to=LocalDate.of(2026,11,8);
  String otherCourse=f.f.db.queryForObject("SELECT id FROM teaching_courses WHERE teacher_id=3",String.class);
  for(String courseId:List.of(otherCourse,UUID.randomUUID().toString())){
   var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,null,null,null,null,"合成学期",courseId);
   assertEquals(404,assertThrows(ResponseStatusException.class,()->f.service.ask(7,new AttendanceAnswerService.Request("看看迟到情况",null,null,null,null,"READ",scope),null)).getStatusCode().value());
  }
  verify(f.model,never()).chatStructured(anyList(),any());
 }
 @Test void explicitDatesWithinThePinnedSemesterInheritItsSemesterButCannotEscapeIt(){
  query("LATE","ATTENDANCE","SUMMARY");plan.put("time",Map.of("mode","RANGE","from","2026-11-02","to","2026-11-08"));
  var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",LocalDate.of(2026,9,7),LocalDate.of(2026,11,15),f.f.classA,null,null,null,"合成学期",h.course);
  var answer=f.service.ask(7,new AttendanceAnswerService.Request("只看11月2到8日",null,null,null,null,"READ",scope),null);
  assertEquals("合成学期",answer.facts().get("semester"));assertEquals("2026-11-02",answer.facts().get("from"));assertEquals("2026-11-08",answer.facts().get("to"));
  plan.put("time",Map.of("mode","RANGE","from","2026-11-14","to","2026-11-16"));
  assertEquals(400,assertThrows(ResponseStatusException.class,()->f.service.ask(7,new AttendanceAnswerService.Request("只看14到16日",null,null,null,null,"READ",scope),null)).getStatusCode().value());
 }
 @Test void incompleteOrContradictoryModelPlanIsRepairedOnceBeforeAnyAnswerIsEmitted(){
  query("EXCUSED","LEAVE_HOURS_REPORT","STUDENTS");plan.put("hourCriteria",Map.of("ratioNumerator",1,"ratioDenominator",5,"comparison","GTE"));
  var valid=f.canonicalPlan(plan);var incomplete=new LinkedHashMap<>(valid);incomplete.remove("hourCriteria");incomplete.remove("time");
  var calls=new java.util.concurrent.atomic.AtomicInteger();var messagesSeen=new ArrayList<List<AiChatMessage>>();
  doAnswer(call->{List<AiChatMessage> messages=call.getArgument(0);messagesSeen.add(List.copyOf(messages));return f.result(f.f.json.writeValueAsString(calls.getAndIncrement()==0?incomplete:valid));}).when(f.model).chatStructured(anyList(),any());
  var deltas=new ArrayList<String>();var answer=f.service.ask(7,new AttendanceAnswerService.Request("不是旷课，是请假占五分之一的",null,null,null),deltas::add);
  assertEquals(2,calls.get());assertEquals(List.of(answer.answer()),deltas);assertEquals(1,h.report(answer).total());
  assertTrue(messagesSeen.get(1).get(3).content().contains("validationError"));assertFalse(messagesSeen.toString().contains(f.f.own));
 }
 @Test void repeatedBadModelPlanFailsWithoutDataOrPartialAnswer(){
  var count=new java.util.concurrent.atomic.AtomicInteger();doAnswer(call->{count.incrementAndGet();return f.result("{\"domain\":\"ATTENDANCE\",\"sql\":\"SELECT * FROM users\"}");}).when(f.model).chatStructured(anyList(),any());
  var deltas=new ArrayList<String>();assertEquals(502,assertThrows(ResponseStatusException.class,()->f.service.ask(7,new AttendanceAnswerService.Request("按我说的查",null,null,null),deltas::add)).getStatusCode().value());
  assertEquals(2,count.get());assertTrue(deltas.isEmpty());
 }
 @Test void personalScheduleAndItsShortFollowupDoNotRequireAcademicBinding(){
  plan.clear();plan.put("domain","PERSONAL_SCHEDULE");
  var answer=ask(8,"我今天有课吗");assertEquals("personal_schedule",answer.mode());assertEquals("",answer.answer());assertNull(answer.query());assertTrue(answer.facts().isEmpty());
  var day=LocalDate.of(2026,11,4);var next=f.service.ask(8,new AttendanceAnswerService.Request("那明天呢",null,null,null,null,"READ",null,new AttendanceAnswerService.Period(day,day,null),"PERSONAL_SCHEDULE"),null);
  assertEquals("personal_schedule",next.mode());var payload=f.f.json.readTree(f.payloads.get(f.payloads.size()-1));assertEquals("PERSONAL_SCHEDULE",payload.path("previousDomain").asString());assertFalse(payload.has("previous"));
  plan.put("domain","OTHER");var ambiguous=f.service.ask(8,new AttendanceAnswerService.Request("那几个呢",null,null,null,null,"READ",null,null,"PERSONAL_SCHEDULE"),null);assertEquals("clarification",ambiguous.mode());
 }
 @Test void aPublicCalendarQuestionCanLeavePrivateScheduleContext(){
  plan.put("domain","OTHER");plan.put("newTopic",true);
  var request=new AttendanceAnswerService.Request("那我几号返校、几号正式上课？",null,null,null,null,"READ",null,null,"PERSONAL_SCHEDULE");
  var deltas=new ArrayList<String>();
  var answer=f.service.ask(8,request,deltas::add);
  assertEquals("not_applicable",answer.mode());assertEquals("",answer.answer());assertNull(answer.query());
  assertTrue(answer.facts().isEmpty());assertTrue(deltas.isEmpty());
 }
 @Test void counselorReviewPlanningAddsAnExplicitReadOnlyInstructionAndDoesNotApprove(){
  String pending=h.submit(f.f.lesson,"SICK");query("EXCUSED","LEAVE_REQUESTS","STUDENTS");
  var captured=new ArrayList<List<AiChatMessage>>();
  doAnswer(call->{List<AiChatMessage> messages=call.getArgument(0);captured.add(List.copyOf(messages));return f.result(f.f.json.writeValueAsString(f.canonicalPlan(plan)));}).when(f.model).chatStructured(anyList(),any());
  var answer=f.service.ask(6,new AttendanceAnswerService.Request("批准这份申请",null,null,null,"CURRENT","REVIEW"),null);
  assertEquals("COUNSELOR",answer.query().view());assertEquals("PENDING",answer.query().requestState());assertTrue(captured.get(0).get(0).content().contains("审批前查找"));assertTrue(captured.get(0).get(0).content().contains("不执行审批"));
  assertEquals("PENDING",f.f.db.queryForObject("SELECT status FROM teaching_attendance_requests WHERE id=?",String.class,pending));
 }
 @Test void longPublicQuestionsReachThePlannerWithoutTruncation(){
  plan.clear();plan.put("domain","OTHER");
  for(int size:List.of(501,10000,50000)){
   String question="请帮我润色这段公开文章："+"文".repeat(size-14)+"结尾";assertEquals(size,question.length());
   var answer=ask(8,question);assertEquals("not_applicable",answer.mode());assertNull(answer.query());assertTrue(answer.facts().isEmpty());
   assertEquals(question,f.f.json.readTree(f.payloads.get(f.payloads.size()-1)).path("question").asString());
  }
 }
 @Test void overFiftyThousandCharactersAreRejectedBeforeCallingTheModel(){
  var error=assertThrows(ResponseStatusException.class,()->ask(8,"文".repeat(50001)));assertEquals(400,error.getStatusCode().value());
  verify(f.model,never()).chatStructured(anyList(),any());
 }
 @Test void longQuestionDoesNotEnterTheBoundedLocalFallbackWhenTheProviderIsUnavailable(){
  doThrow(new IllegalStateException("synthetic provider offline")).when(f.model).chatStructured(anyList(),any());
  var error=assertThrows(ResponseStatusException.class,()->ask(8,"文".repeat(501)));assertEquals(503,error.getStatusCode().value());assertTrue(error.getReason().contains("重试"));
  verify(f.model,times(1)).chatStructured(anyList(),any());
 }
 @Test void inputCapacityAndQuotaRejectionsRemainIntactWithoutTruncatingOrFallingBack(){
  var guard=new com.campusai.ai.usage.AiSpendGuard(null,null,true,java.math.BigDecimal.TEN,java.math.BigDecimal.TEN,48000);
  String question="文".repeat(20000);var originals=new ArrayList<String>();
  doAnswer(call->{List<AiChatMessage> messages=call.getArgument(0);originals.add(messages.get(1).content());return guard.reserve("synthetic","synthetic",messages,2000);}).when(f.model).chatStructured(anyList(),any());
  var capacity=assertThrows(ResponseStatusException.class,()->ask(8,question));assertEquals(413,capacity.getStatusCode().value());assertEquals(question,f.f.json.readTree(originals.get(0)).path("question").asString());
  var quota=new ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"合成预算不足");doThrow(quota).when(f.model).chatStructured(anyList(),any());
  assertSame(quota,assertThrows(ResponseStatusException.class,()->ask(7,"本学期旷课的人")));
  verify(f.model,times(2)).chatStructured(anyList(),any());
 }
}
