package com.campusai.controller;
import com.campusai.teaching.*;
import com.campusai.ai.client.*;
import com.campusai.ai.model.*;
import com.campusai.ai.usage.*;
import com.campusai.mapper.UserMapper;
import com.campusai.search.OfficialWebResearchService;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;import java.util.*;
import static org.junit.jupiter.api.Assertions.*;import static org.mockito.Mockito.*;
@Timeout(30) class AttendanceAnswerServiceTest {
 TeachingAnalyticsHttpTest f;AttendanceAnswerService service;AiModelClient model;AiUsageRecorder usage;UserMapper users;OfficialWebResearchService officialResearch;Map<String,Object> interpretation;List<String> payloads;Runnable during;
 @BeforeEach void setup() throws Exception {
  f=new TeachingAnalyticsHttpTest();f.setup();f.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN leave_type VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED'");f.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN parent_leave_id VARCHAR(36)");model=mock(AiModelClient.class);usage=mock(AiUsageRecorder.class);users=mock(UserMapper.class);payloads=new ArrayList<>();
  when(users.findById(anyLong())).thenAnswer(a->{long id=a.getArgument(0);User u=new User();u.setId(id);u.setStatus(1);u.setSchoolId(id==9?2L:1L);u.setRole(id==1||id==9?"ADMIN":"STUDENT");return u;});
  interpretation=new LinkedHashMap<>(Map.of("view","AUTO","className","","student","","teacher","","course","","grouping","STUDENTS","metric","ABSENT"));
  when(model.chatStructured(anyList(),any())).thenAnswer(a->{
   List<AiChatMessage> messages=a.getArgument(0);payloads.add(messages.get(1).content());
   return result(f.json.writeValueAsString(canonicalPlan(interpretation)));
  });
  var analytics=spy(new TeachingAnalyticsService(f.db,f.teaching,false));
  doAnswer(call->{Object facts=call.callRealMethod();if(during!=null)during.run();return facts;})
    .when(analytics).overview(anyLong(),any());
  var register=spy(new AttendanceRegisterService(f.db,f.teaching,f.clock));
  doAnswer(call->{Object facts=call.callRealMethod();if(during!=null)during.run();return facts;})
    .when(register).materials(anyLong(),any(),anyString(),anyString(),anyString(),anyString());
  officialResearch=mock(OfficialWebResearchService.class);
  when(officialResearch.usesZhongdeAcademicNotices(1L)).thenReturn(true);
  service=new AttendanceAnswerService(f.teaching,analytics,users,model,id->{},usage,f.json,register,officialResearch);
 }
 AiModelResult result(String content){return new AiModelResult("deepseek","synthetic",content,100,100,200);}
 // Test fixtures always return a complete model schema; production never fills omitted model fields.
 Map<String,Object> canonicalPlan(Map<String,Object> source){
  if(source.containsKey("clarification")||Set.of("OTHER","PERSONAL_SCHEDULE","CLASS_CHECK_IN","DATA_READS").contains(Objects.toString(source.get("domain"),"")))return source;
  var plan=new LinkedHashMap<String,Object>(source);plan.putIfAbsent("domain","ATTENDANCE");plan.putIfAbsent("records","ATTENDANCE");plan.putIfAbsent("leaveType","ALL");plan.putIfAbsent("requestState","ALL");plan.putIfAbsent("time",Map.of("mode","REQUEST"));
  if(!plan.containsKey("hourCriteria"))plan.put("hourCriteria",null);
  if(plan.get("hourCriteria") instanceof Map<?,?> raw){var criteria=new LinkedHashMap<String,Object>();raw.forEach((key,value)->criteria.put(key.toString(),value));criteria.putIfAbsent("minimumHours",null);criteria.putIfAbsent("ratioNumerator",null);criteria.putIfAbsent("ratioDenominator",null);criteria.putIfAbsent("comparison","GTE");criteria.putIfAbsent("either",false);plan.put("hourCriteria",criteria);}
  var options=new LinkedHashMap<String,Object>();if(plan.get("options") instanceof Map<?,?> raw)raw.forEach((key,value)->options.put(key.toString(),value));
  options.putIfAbsent("metrics",Objects.equals(plan.get("metric"),"ALL")?List.of():List.of((String)plan.get("metric")));options.putIfAbsent("ranked",false);options.putIfAbsent("ascending",false);options.putIfAbsent("limit",20);options.putIfAbsent("countPeople",false);plan.put("options",options);return plan;
 }
 AttendanceAnswerService.Request request(){return new AttendanceAnswerService.Request("本周有哪些缺勤学生？",LocalDate.of(2026,11,2),LocalDate.of(2026,11,8),null);}
 AttendanceAnswerService.Response ask(long user){return service.ask(user,request(),x->{});}
 @SuppressWarnings("unchecked") long count(AttendanceAnswerService.Response r,String key){return ((Number)((Map<String,Object>)r.facts().get("summary")).get(key)).longValue();}
 @AfterEach void close()throws Exception{f.close();}
 @Test void shortPublicHolidayFollowUpKeepsThePublicConversationAndRespectsPrivateContext(){
  interpretation=Map.of("domain","PERSONAL_SCHEDULE");
  for(String question:List.of("那天还上课吗？","那需要补班吗？","那2028年呢？")){
   var reply=service.ask(4,new AttendanceAnswerService.Request(question,null,null,null),null);
   assertEquals("not_applicable",reply.mode(),question);
   assertNull(reply.query());
   assertTrue(reply.facts().isEmpty());
  }
  verifyNoInteractions(model);
  var prior=new AttendanceAnswerService.Request("那天还上课吗？",null,null,null,null,"READ",null,null,"PERSONAL_SCHEDULE");
  assertEquals("personal_schedule",service.ask(4,prior,null).mode());
  var own=new AttendanceAnswerService.Request("那天我还有课吗？",null,null,null);
  assertEquals("personal_schedule",service.ask(4,own,null).mode());
  assertEquals(2,payloads.size());
 }
 @Test void customReadsCompareRealRangesAndReuseOnlyTheChosenConditions(){
  var first=Map.<String,Object>of("tool","ATTENDANCE","view","SECRETARY","metric","ABSENT","time",Map.of("mode","RANGE","from","2026-11-02","to","2026-11-08"));
  var second=Map.<String,Object>of("tool","ATTENDANCE","view","SECRETARY","metric","LATE","time",Map.of("mode","RANGE","from","2026-11-02","to","2026-11-08"));
  interpretation=Map.of("domain","DATA_READS","operation","COMPARE","reads",List.of(first,second));
  var deltas=new ArrayList<String>();
  var answer=service.ask(7,new AttendanceAnswerService.Request("对比两项考勤记录，缺勤和迟到各多少",null,null,null),deltas::add);
  assertEquals("CAMPUS_DATA",answer.facts().get("type"));assertTrue(answer.answer().contains("人次"),answer.answer());
  assertEquals(answer.answer(),String.join("",deltas));assertTrue(deltas.size()>=2);
  @SuppressWarnings("unchecked") var previous=(List<Map<String,Object>>)answer.facts().get("readContext");
  assertEquals(2,previous.size());
  interpretation=Map.of("domain","DATA_READS","operation","REPORT","reads",List.of(Map.of("prior",2,"metric","EARLY_LEAVE")));
  var follow=service.ask(7,new AttendanceAnswerService.Request("第二项换成早退，日期照旧",null,null,answer.query(),"","READ",null,null,"CAMPUS_DATA",null,previous),null);
  assertTrue(follow.answer().contains("早退")&&follow.answer().contains("2026-11-02"),follow.answer());
  var prompt=payloads.get(payloads.size()-1);assertTrue(prompt.contains("previousReads"));assertFalse(prompt.contains("DATABASE_FACTS"));
 }
 @Test void protectedPlansDiscardAllOutputIfALaterStepIsOutsideTheStudentsRole(){
  var range=Map.of("mode","RANGE","from","2026-11-02","to","2026-11-08");
  interpretation=Map.of("domain","DATA_READS","operation","REPORT","reads",List.of(
      Map.of("tool","ATTENDANCE","view","STUDENT","metric","LATE","time",range),
      Map.of("tool","ATTENDANCE","view","SECRETARY","metric","ABSENT","time",range)));
  var deltas=new ArrayList<String>();
  var ex=assertThrows(ResponseStatusException.class,()->service.ask(4,new AttendanceAnswerService.Request("比较两个考勤范围",null,null,null),deltas::add));
  assertEquals(403,ex.getStatusCode().value());assertTrue(deltas.isEmpty());
 }
 @Test void onlyStableEntityKeysIntersectAndBadPlanFieldsCannotProduceResults(){
  var range=Map.of("mode","RANGE","from","2026-11-02","to","2026-11-08");
  var set=Map.<String,Object>of("tool","ATTENDANCE","view","SECRETARY","metric","ABSENT","grouping","STUDENTS","time",range);
  interpretation=Map.of("domain","DATA_READS","operation","INTERSECT","reads",List.of(set,set));
  var same=service.ask(7,new AttendanceAnswerService.Request("哪些同学同时符合两组条件",null,null,null),null);
  assertTrue(same.answer().contains("两组条件都符合的学生共 1 人"),same.answer());
  interpretation=Map.of("domain","DATA_READS","operation","FIRST_ONLY","reads",List.of(set,set));
  var diff=service.ask(7,new AttendanceAnswerService.Request("只在哪组出现",null,null,null),null);
  assertTrue(diff.answer().contains("仅在第一组条件中查到的学生共 0 人"),diff.answer());
  interpretation=Map.of("domain","DATA_READS","operation","REPORT","reads",List.of(Map.of("tool","ATTENDANCE","arbitraryTable","unavailable")));
  var chunks=new ArrayList<String>();
  assertThrows(ResponseStatusException.class,()->service.ask(7,new AttendanceAnswerService.Request("查询考勤数据",null,null,null),chunks::add));
  assertTrue(chunks.isEmpty());
 }

 @Test void simpleFirstPersonQuestionChecksOwnLessonsWithoutAPlanner(){
  f.set(f.lesson,f.own,"ABSENT");
  var response=service.ask(4,new AttendanceAnswerService.Request("我有旷课吗",null,null,null,"合成学期"),null);
  assertEquals("STUDENT",response.query().view());
  assertEquals("ABSENT",response.query().metric());
  assertEquals("SUMMARY",response.query().grouping());
  assertTrue(response.answer().contains("你有"),response.answer());
  assertFalse(response.answer().contains("人次"),response.answer());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(2,
      new AttendanceAnswerService.Request("我有旷课吗",null,null,null,"合成学期"),null)).getStatusCode().value());
  verifyNoInteractions(model);
 }
 @Test void approachingCourseRatioAndShortFollowupReadOwnSemesterFromDatabase(){
  String courseId=UUID.randomUUID().toString();
  var input=new TeachingService.CourseInput(courseId,f.classA,2L,"合成近门槛课程","合成学期",
      LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(1,2,3,4,5,6),"合成教室");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(input,"合成甲班",List.of(f.own)));
  String first=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at LIMIT 1",String.class,courseId);
  f.set(first,f.own,"ABSENT");
  var result=service.ask(4,new AttendanceAnswerService.Request("那我旷快要到1/3的课吗",null,null,null,"合成学期"),null);
  assertEquals("PERSONAL_COURSE_PROXIMITY",result.facts().get("type"));
  assertTrue(result.answer().contains("合成近门槛课程"),result.answer());
  assertTrue(result.answer().contains("再旷 2 课时"),result.answer());
  assertTrue(result.answer().contains("待点名"));
  assertFalse(result.answer().contains("合成乙班"));
  var previousPeriod=new AttendanceAnswerService.Period(
      LocalDate.parse(result.facts().get("from").toString()),LocalDate.parse(result.facts().get("to").toString()),"合成学期");
  var followup=service.ask(4,new AttendanceAnswerService.Request("快到了有吗",null,null,result.query(),null,"READ",null,previousPeriod,"ATTENDANCE"),null);
  assertEquals(result.answer(),followup.answer());
  assertEquals(result.query(),followup.query());
  var namedGoal=service.ask(4,new AttendanceAnswerService.Request("哪门课快到三分之一了",null,null,result.query(),null,"READ",null,previousPeriod,"ATTENDANCE"),null);
  assertEquals(result.answer(),namedGoal.answer());
  var suggested=service.ask(4,new AttendanceAnswerService.Request("我有没有缺勤快到三分之一的课？",null,null,null,"合成学期"),null);
  assertEquals(result.answer(),suggested.answer());
  var differentCourse=service.ask(4,new AttendanceAnswerService.Request("我的《合成另一门课》旷课快到三分之一了吗",null,null,null,"合成学期"),null);
  assertEquals("合成另一门课",differentCourse.query().course());
  assertFalse(differentCourse.answer().contains("合成近门槛课程"),differentCourse.answer());
  verifyNoInteractions(model);
 }
 @Test void hypotheticalAbsenceKeepsTheCourseAndCountsAcademicHoursWithoutWriting() {
  String courseId=UUID.randomUUID().toString();
  var input=new TeachingService.CourseInput(courseId,f.classA,2L,"合成试算课程","合成学期",
      LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(1,2,3,4,5,6),"合成教室");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(input,"合成甲班",List.of(f.own)));
  var lessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,courseId);
  f.set(lessons.get(0),f.own,"ABSENT");
  f.set(lessons.get(1),f.own,"EXCUSED");
  f.set(lessons.get(4),f.own,"ABSENT");
  var summary=service.ask(4,new AttendanceAnswerService.Request(
      "我的《合成试算课程》截至9月23日旷课快到三分之一了吗？",null,null,null,"合成学期"),null);
  var period=new AttendanceAnswerService.Period(LocalDate.parse(summary.facts().get("from").toString()),
      LocalDate.parse(summary.facts().get("to").toString()),"合成学期",LocalDate.of(2026,9,23));
  List<String> streamed=new ArrayList<>();
  var next=service.ask(4,new AttendanceAnswerService.Request("那这门课再缺一节就超过了吗？",null,null,
      summary.query(),null,"READ",null,period,"PERSONAL_COURSE_PROXIMITY"),streamed::add);
  assertEquals("PERSONAL_COURSE_PROXIMITY",next.facts().get("type"),next.answer());
  assertEquals(courseId,next.query().focusedCourseId());
  assertEquals("2026-09-23",next.facts().get("asOf"));
  assertTrue(next.answer().contains("9月30日 08:30"),next.answer());
  assertTrue(next.answer().contains("4 / 12 课时"),next.answer());
  assertTrue(next.answer().contains("正好是 1/3"),next.answer());
  assertTrue(next.answer().contains("还差 1 课时才会超过"),next.answer());
  assertTrue(next.answer().contains("已登记请假 2 课时"),next.answer());
  assertEquals(List.of(next.answer()),streamed);
  var more=service.ask(4,new AttendanceAnswerService.Request("那再缺三学时会超过三分之一吗？",null,null,
      next.query(),null,"READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertTrue(more.answer().contains("5 / 12 课时"),more.answer());
  assertTrue(more.answer().contains("会超过 1/3"),more.answer());
  var inclusive=service.ask(4,new AttendanceAnswerService.Request("那再缺两课时就达到吗？",null,null,
      more.query(),null,"READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertTrue(inclusive.answer().contains("4 / 12 课时，会达到 1/3"),inclusive.answer());
  var current=new AttendanceAnswerService.Period(period.from(),period.to(),period.semester(),null);
  var finished=service.ask(4,new AttendanceAnswerService.Request("那下一节课也不去呢？",null,null,
      more.query(),null,"READ",null,current,"PERSONAL_COURSE_PROXIMITY"),null);
  assertTrue(finished.answer().contains("未查到该课课次"),finished.answer());
  var otherUser=service.ask(5,new AttendanceAnswerService.Request("那再缺三学时呢？",null,null,
      next.query(),null,"READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals("clarification",otherUser.mode());
  assertTrue(otherUser.facts().isEmpty());
  assertEquals(2,f.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance a JOIN teaching_lessons l ON l.id=a.lesson_id"
      +" WHERE l.course_id=? AND a.student_id=? AND a.status='ABSENT'",Integer.class,courseId,f.own));
  verifyNoInteractions(model);
 }
 @Test void standaloneAbsenceProjectionUsesOwnCourseAndStartsFreshWhenNamedCourseChanges(){
  String first=UUID.randomUUID().toString(),second=UUID.randomUUID().toString();
  var start=LocalDate.of(2026,9,7);
  var weeks=List.of(1,2,3,4,5,6);
  var firstCourse=new TeachingService.CourseInput(first,f.classA,2L,"合成数据库","合成学期",start,3,"08:30","10:05",weeks,"合成教室");
  var secondCourse=new TeachingService.CourseInput(second,f.classA,2L,"合成 计算机网络","合成学期",start,4,"08:30","10:05",weeks,"合成教室");
  for(var course:List.of(firstCourse,secondCourse)){
   f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(course,"合成甲班",List.of(f.own)));
   var lessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course.id());
   f.set(lessons.get(0),f.own,"ABSENT");
   f.set(lessons.get(4),f.own,"ABSENT");
  }
  var direct=service.ask(4,new AttendanceAnswerService.Request(
      "假设我的《合成数据库》截至9月23日再缺两课时会超过三分之一吗？",null,null,null),null);
  assertEquals(first,direct.query().focusedCourseId());
  assertEquals("2026-09-23",direct.facts().get("asOf"));
  assertTrue(direct.answer().contains("4 / 12 课时，正好是 1/3"),direct.answer());
  var prior=service.ask(4,new AttendanceAnswerService.Request("那再旷三学时会超过50%吗？",null,null,direct.query(),
      null,"READ",null,coursePeriod(direct),"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals("2026-09-23",prior.facts().get("asOf"));
  assertEquals(2,prior.query().absenceCriteria().courseDenominator());
  var switched=service.ask(4,new AttendanceAnswerService.Request("合成计算机网络这门课我再旷两课时会超过吗？",
      null,null,prior.query(),null,"READ",null,coursePeriod(prior),"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals(second,switched.query().focusedCourseId());
  assertFalse(switched.facts().containsKey("asOf"));
  assertTrue(switched.answer().contains("6 / 12 课时，会超过 1/3"),switched.answer());
  var impossible=service.ask(4,new AttendanceAnswerService.Request("合成计算机网络再旷十课时会超过吗？",null,null,null),null);
  assertTrue(impossible.answer().contains("会超出整门课的总学时"),impossible.answer());
  var missing=service.ask(4,new AttendanceAnswerService.Request("如果我再旷两课时会超过三分之一吗？",null,null,null),null);
  assertEquals("clarification",missing.mode());
  assertTrue(missing.answer().contains("试算的课程名"));
  var unavailable=service.ask(5,new AttendanceAnswerService.Request("合成计算机网络再旷两课时会超过三分之一吗？",
      null,null,null),null);
  assertEquals("clarification",unavailable.mode());
  assertTrue(unavailable.facts().isEmpty());
  verifyNoInteractions(model);
 }
 @Test void singleDisplayedCourseKeepsItsIdentityAfterOtherAttendanceChanges(){
  f.db.update("UPDATE teaching_attendance SET status='ON_TIME' WHERE student_id=?",f.own);
  String firstCourse=UUID.randomUUID().toString(), secondCourse=UUID.randomUUID().toString();
  var first=new TeachingService.CourseInput(firstCourse,f.classA,2L,"合成原先显示的课","合成学期",
      LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(1,2,3,4,5,6),"合成教室甲");
  var second=new TeachingService.CourseInput(secondCourse,f.classA,2L,"合成后来接近的课","合成学期",
      LocalDate.of(2026,9,7),4,"08:30","10:05",List.of(1,2,3,4,5,6),"合成教室乙");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(first,"合成甲班",List.of(f.own)));
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(second,"合成甲班",List.of(f.own)));
  var original=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,firstCourse);
  var other=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,secondCourse);
  f.set(original.get(0),f.own,"ABSENT");
  f.set(original.get(1),f.own,"EXCUSED");
  var summary=service.ask(4,new AttendanceAnswerService.Request("我有没有缺勤快到三分之一的课？",null,null,null,"合成学期"),null);
  assertEquals("",summary.query().course());
  assertEquals(firstCourse,summary.query().focusedCourseId(),summary.answer());
  assertTrue(summary.answer().contains("2 / 12 课时"),summary.answer());
  assertTrue(summary.answer().contains("已登记请假 2 课时"),summary.answer());
  f.set(other.get(0),f.own,"ABSENT");
  f.set(other.get(1),f.own,"ABSENT");
  var period=new AttendanceAnswerService.Period(LocalDate.parse(summary.facts().get("from").toString()),
      LocalDate.parse(summary.facts().get("to").toString()),"合成学期");
  var details=service.ask(4,new AttendanceAnswerService.Request("那这门课具体是哪几次？",null,null,summary.query(),null,
      "READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals(firstCourse,details.query().focusedCourseId());
  assertEquals(List.of(original.get(0)),((AttendanceRegisterService.AbsenceRecords)details.facts().get("absenceRecords"))
      .items().stream().map(AttendanceRegisterService.AbsenceRecord::lessonId).toList());
  var assessment=service.ask(4,new AttendanceAnswerService.Request("那我现在还能参加考试吗？",null,null,summary.query(),null,
      "READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals(firstCourse,assessment.query().focusedCourseId());
  assertTrue(assessment.answer().contains("合成原先显示的课"),assessment.answer());
  assertFalse(assessment.answer().contains("合成后来接近的课"),assessment.answer());
  var others=service.ask(4,new AttendanceAnswerService.Request("那其他课呢？",null,null,details.query(),null,
      "READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals(secondCourse,others.query().focusedCourseId());
  assertTrue(others.answer().contains("合成后来接近的课"),others.answer());
  assertFalse(others.answer().contains("合成原先显示的课"),others.answer());
  var all=service.ask(4,new AttendanceAnswerService.Request("那所有课呢？",null,null,details.query(),null,
      "READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertNull(all.query().focusedCourseId());
  assertTrue(all.answer().contains("合成原先显示的课"),all.answer());
  assertTrue(all.answer().contains("合成后来接近的课"),all.answer());
  var ambiguous=service.ask(4,new AttendanceAnswerService.Request("那这门课具体是哪几次？",null,null,all.query(),null,
      "READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals("clarification",ambiguous.mode());
  assertTrue(ambiguous.answer().contains("请说出要核对的课程名"),ambiguous.answer());
  var anotherStudent=service.ask(5,new AttendanceAnswerService.Request("那这门课具体是哪几次？",null,null,details.query(),null,
      "READ",null,period,"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals("clarification",anotherStudent.mode());
  assertFalse(anotherStudent.answer().contains("合成原先显示的课"),anotherStudent.answer());
  verifyNoInteractions(model);
 }
 @Test void policyAndSiteHelpQuestionsHandOffWithoutCallingThePrivatePlanner(){
  for(String question:List.of("旷课三分之一还能考吗？","旷课二十学时会被处分吗？","我请三天假找谁批？","那高职呢？","那刚好50学时呢？","那四天呢？",
          "我的登录密码是多少", "怎么修改这个网站的登录密码？", "Campthink账号密码怎么改",
          "签到二维码过期怎么办", "提示此浏览器已绑定另一位学生。", "本轮签到结束了，还能补签吗",
          "2026年下半年英语四级笔试要带身份证吗？")){
   var reply=service.ask(4,new AttendanceAnswerService.Request(question,null,null,null),null);
   assertEquals("not_applicable",reply.mode(),question);
   assertNull(reply.query());
  }
  verifyNoInteractions(model);
  interpretation=Map.of("clarification","请明确要查哪个范围。");
  var privateReply=service.ask(4,new AttendanceAnswerService.Request("我想查我的请假申请批了吗？",null,null,null),null);
  assertEquals("clarification",privateReply.mode());
  verify(model).chatStructured(anyList(),any());
 }
 @Test void recordedLeaveFollowupsKeepTheSelectedCourseAndAttendanceCutoff(){
  String firstCourse=UUID.randomUUID().toString(), secondCourse=UUID.randomUUID().toString();
  var first=new TeachingService.CourseInput(firstCourse,f.classA,2L,"合成需要核对的课","合成学期",
      LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(1,2,3,4,5,6),"合成教室甲");
  var second=new TeachingService.CourseInput(secondCourse,f.classA,2L,"合成另一门课","合成学期",
      LocalDate.of(2026,9,7),4,"08:30","10:05",List.of(1,2,3,4,5,6),"合成教室乙");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(first,"合成甲班",List.of(f.own)));
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(second,"合成甲班",List.of(f.own)));
  var firstLessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,firstCourse);
  var secondLessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,secondCourse);
  f.db.update("UPDATE teaching_attendance SET status='ON_TIME' WHERE student_id=?",f.own);
  f.set(firstLessons.get(0),f.own,"ABSENT");
  f.set(firstLessons.get(1),f.own,"EXCUSED");
  f.set(firstLessons.get(3),f.own,"EXCUSED");
  f.set(secondLessons.get(0),f.own,"EXCUSED");
  f.set(secondLessons.get(1),f.own,"UNKNOWN");
  f.set(secondLessons.get(2),f.own,"ABSENT");

  var summary=service.ask(4,new AttendanceAnswerService.Request("我的《合成需要核对的课》截至9月23日旷课快到三分之一了吗？",
      null,null,null,"合成学期"),null);
  assertEquals(firstCourse,summary.query().focusedCourseId());
  assertTrue(summary.answer().contains("2 / 12 课时"),summary.answer());
  assertFalse(summary.answer().contains("待点名"),summary.answer());
  var period=coursePeriod(summary);
  var deltas=new ArrayList<String>();
  var count=service.ask(4,new AttendanceAnswerService.Request("那这门课请假多少课时？",null,null,summary.query(),null,
      "READ",null,period,"PERSONAL_COURSE_PROXIMITY"),deltas::add);
  assertEquals("facts",count.mode(),count.answer());
  assertEquals("EXCUSED",count.query().metric());
  assertEquals(firstCourse,count.query().focusedCourseId());
  assertEquals("2026-09-23",count.facts().get("asOf"));
  assertTrue(count.answer().contains("1 次已登记请假，已核对 2 课时"),count.answer());
  assertEquals(List.of(count.answer()),deltas);

  var details=service.ask(4,new AttendanceAnswerService.Request("具体是哪几节？",null,null,count.query(),null,
      "READ",null,coursePeriod(count),"PERSONAL_COURSE_PROXIMITY"),null);
  var records=(AttendanceRegisterService.HourRecords)details.facts().get("recordedLeaveRecords");
  assertEquals(List.of(firstLessons.get(1)),records.items().stream().map(AttendanceRegisterService.HourRecord::lessonId).toList());
  assertTrue(details.answer().contains("9月16日 08:30"),details.answer());
  assertFalse(details.facts().containsKey("absenceRecords"));
  var absence=service.ask(4,new AttendanceAnswerService.Request("那这门课的旷课明细？",null,null,details.query(),null,
      "READ",null,coursePeriod(details),"PERSONAL_COURSE_PROXIMITY"),null);
  var absentRecords=(AttendanceRegisterService.AbsenceRecords)absence.facts().get("absenceRecords");
  assertEquals(List.of(firstLessons.get(0)),absentRecords.items().stream().map(AttendanceRegisterService.AbsenceRecord::lessonId).toList());

  var earlier=service.ask(4,new AttendanceAnswerService.Request("那截至9月9日呢？",null,null,count.query(),null,
      "READ",null,coursePeriod(count),"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals("2026-09-09",earlier.facts().get("asOf"));
  assertTrue(earlier.answer().contains("暂无已登记的请假课次"),earlier.answer());
  var other=service.ask(4,new AttendanceAnswerService.Request("我的《合成另一门课》请假的是哪几节课？",null,null,count.query(),null,
      "READ",null,coursePeriod(count),"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals(secondCourse,other.query().focusedCourseId());
  assertTrue(other.answer().contains("还有 1 节课待点名"),other.answer());
  assertTrue(other.answer().contains("9月10日 08:30"),other.answer());

  var all=service.ask(4,new AttendanceAnswerService.Request("我有没有缺勤快到三分之一的课？",null,null,null,"合成学期"),null);
  assertNull(all.query().focusedCourseId(),all.answer());
  var ambiguous=service.ask(4,new AttendanceAnswerService.Request("那请假多少课时？",null,null,all.query(),null,
      "READ",null,coursePeriod(all),"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals("clarification",ambiguous.mode());
  var privateResult=service.ask(5,new AttendanceAnswerService.Request("这门课请假多少课时？",null,null,count.query(),null,
      "READ",null,coursePeriod(count),"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals("clarification",privateResult.mode());
  assertFalse(privateResult.facts().containsKey("recordedLeave"));
  verifyNoInteractions(model);
 }
 private AttendanceAnswerService.Period coursePeriod(AttendanceAnswerService.Response answer){
  var facts=answer.facts();
  return new AttendanceAnswerService.Period(LocalDate.parse(facts.get("from").toString()),
      LocalDate.parse(facts.get("to").toString()),facts.get("semester").toString(),
      facts.get("asOf")==null?null:LocalDate.parse(facts.get("asOf").toString()));
 }
 @Test void ownCourseCutoffKeepsTheTermDenominatorAndContinuesTheSameDate(){
  String courseId=UUID.randomUUID().toString();
  var input=new TeachingService.CourseInput(courseId,f.classA,2L,"合成时点课程","合成学期",
      LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(1,2,3,4,5,6),"合成教室");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(input,"合成甲班",List.of(f.own)));
  var lessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,courseId);
  f.set(lessons.get(1),f.own,"ABSENT");
  f.set(lessons.get(3),f.own,"ABSENT");

  var first=service.ask(4,new AttendanceAnswerService.Request(
      "我的《合成时点课程》截至2026/09/23旷课快到三分之一了吗？",null,null,null,"合成学期"),null);
  assertEquals("PERSONAL_COURSE_PROXIMITY",first.facts().get("type"),first.answer());
  assertEquals("2026-09-23",first.facts().get("asOf"));
  assertTrue(first.answer().contains("2 / 12 课时"),first.answer());
  assertTrue(first.answer().contains("再旷 2 课时"),first.answer());
  var firstRecords=(AttendanceRegisterService.AbsenceRecords)first.facts().get("absenceRecords");
  assertEquals(1,firstRecords.total());
  assertEquals(lessons.get(1),firstRecords.items().get(0).lessonId());
  assertEquals(2,firstRecords.items().get(0).absenceHours());
  var previousPeriod=new AttendanceAnswerService.Period(
      LocalDate.parse(first.facts().get("from").toString()),LocalDate.parse(first.facts().get("to").toString()),
      "合成学期",LocalDate.parse(first.facts().get("asOf").toString()));
  var sameDate=service.ask(4,new AttendanceAnswerService.Request("那，还差多少课时？",null,null,first.query(),null,
      "READ",null,previousPeriod,"ATTENDANCE"),null);
  assertEquals(first.answer(),sameDate.answer());
  var details=service.ask(4,new AttendanceAnswerService.Request("那，具体是哪几次？",null,null,first.query(),null,
      "READ",null,previousPeriod,"PERSONAL_COURSE_PROXIMITY"),null);
  assertEquals(true,details.facts().get("recordsListed"));
  assertEquals("2026-09-23",details.facts().get("asOf"));
  assertEquals(firstRecords,details.facts().get("absenceRecords"));
  assertTrue(details.answer().contains("9月16日 08:30 · 合成时点课程 · 2 课时"),details.answer());
  assertFalse(details.answer().contains("9月30日"),details.answer());
  var anotherOwner=service.ask(5,new AttendanceAnswerService.Request("那，具体是哪几次？",null,null,first.query(),null,
      "READ",null,previousPeriod,"PERSONAL_COURSE_PROXIMITY"),null);
  var otherRecords=(AttendanceRegisterService.AbsenceRecords)anotherOwner.facts().get("absenceRecords");
  assertTrue(otherRecords==null||otherRecords.total()==0,anotherOwner.answer());
  assertFalse(anotherOwner.answer().contains("9月16日 08:30"),anotherOwner.answer());
  var later=service.ask(4,new AttendanceAnswerService.Request("那截至10月14日呢？",null,null,first.query(),null,
      "READ",null,previousPeriod,"ATTENDANCE"),null);
  assertEquals("2026-10-14",later.facts().get("asOf"));
  assertTrue(later.answer().contains("4 / 12 课时"),later.answer());
  assertTrue(later.answer().contains("已达到 1/3"),later.answer());
  var laterRecords=(AttendanceRegisterService.AbsenceRecords)later.facts().get("absenceRecords");
  assertEquals(List.of(lessons.get(3),lessons.get(1)),laterRecords.items().stream().map(AttendanceRegisterService.AbsenceRecord::lessonId).toList());
  var assessmentRequest=new AttendanceAnswerService.Request("那，我还能参加考试吗？",null,null,first.query(),null,
      "READ",null,previousPeriod,"PERSONAL_COURSE_PROXIMITY");
  var assessment=service.ask(4,assessmentRequest,null);
  assertEquals("facts",assessment.mode(),assessment.answer());
  assertEquals("2026-09-23",assessment.facts().get("asOf"));
  assertTrue(assessment.answer().contains("已确认旷课低于三分之一"),assessment.answer());
  assertTrue(assessment.answer().contains("这门课")||assessment.answer().contains("合成时点课程"),assessment.answer());
  assertEquals(firstRecords,assessment.facts().get("absenceRecords"));
  assertEquals(2,((List<?>)assessment.facts().get("assessmentSources")).size());
  var todayAssessment=service.ask(4,new AttendanceAnswerService.Request("那我现在还能参加考试吗？",null,null,first.query(),null,
      "READ",null,previousPeriod,"PERSONAL_COURSE_PROXIMITY"),null);
  assertTrue(todayAssessment.answer().contains("已确认旷课刚好是三分之一"),todayAssessment.answer());
  assertTrue(todayAssessment.answer().contains("还有 4 节课待点名"),todayAssessment.answer());
  assertTrue(todayAssessment.answer().contains("以学校正式通知为准"),todayAssessment.answer());
  var ordinary=new AttendanceAnswerService.Query("STUDENT","","","","合成时点课程","SUMMARY","ABSENT");
  var oneDay=new AttendanceAnswerService.Period(LocalDate.of(2026,9,16),LocalDate.of(2026,9,16),"");
  var assessmentAfterCount=service.ask(4,new AttendanceAnswerService.Request("那还有考试资格吗？",null,null,ordinary,null,
      "READ",null,oneDay,"ATTENDANCE"),null);
  assertEquals("facts",assessmentAfterCount.mode(),assessmentAfterCount.answer());
  assertEquals("合成学期",assessmentAfterCount.facts().get("semester"));
  assertTrue(assessmentAfterCount.answer().contains("已确认旷课 4 课时，该学期总计 12 课时"),assessmentAfterCount.answer());
  assertEquals(2,((AttendanceRegisterService.AbsenceRecords)assessmentAfterCount.facts().get("absenceRecords")).total());
  var olderCourse=new TeachingService.CourseInput(UUID.randomUUID().toString(),f.classA,2L,"合成时点课程","合成上学期",
      LocalDate.of(2026,3,2),3,"08:30","10:05",List.of(1),"合成教室");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(olderCourse,"合成甲班",List.of(f.own)));
  var bothTerms=new AttendanceAnswerService.Period(LocalDate.of(2026,3,1),LocalDate.of(2026,9,16),"");
  var ambiguous=service.ask(4,new AttendanceAnswerService.Request("那还有考试资格吗？",null,null,ordinary,null,
      "READ",null,bothTerms,"ATTENDANCE"),null);
  assertEquals("clarification",ambiguous.mode(),ambiguous.answer());
  assertTrue(ambiguous.answer().contains("补充学期名称"),ambiguous.answer());
  when(officialResearch.usesZhongdeAcademicNotices(1L)).thenReturn(false);
  var withoutRules=service.ask(4,assessmentRequest,null);
  assertTrue(withoutRules.answer().contains("已确认旷课 2 课时"),withoutRules.answer());
  assertFalse(withoutRules.facts().containsKey("assessmentSources"));
  assertFalse(withoutRules.answer().contains("三分之一"),withoutRules.answer());
  var lastWeek=service.ask(4,new AttendanceAnswerService.Request("那，截至上周呢？",null,null,first.query(),null,
      "READ",null,previousPeriod,"ATTENDANCE"),null);
  assertEquals("2026-11-01",lastWeek.facts().get("asOf"));
  assertTrue(lastWeek.answer().contains("4 / 12 课时"),lastWeek.answer());
  var zero=service.ask(4,new AttendanceAnswerService.Request(
      "我的《合成时点课程》截至9月10日旷课快到三分之一了吗？",null,null,null,"合成学期"),null);
  assertTrue(zero.answer().contains("0 / 12 课时"),zero.answer());
  assertFalse(zero.answer().contains("未查到"),zero.answer());
  var future=service.ask(4,new AttendanceAnswerService.Request(
      "我的《合成时点课程》截至明天旷课快到三分之一了吗？",null,null,null,"合成学期"),null);
  assertEquals("clarification",future.mode());
  assertTrue(future.answer().contains("截止日期还没到"));
  verifyNoInteractions(model);
 }
 @Test void eachRoleUsesExistingCapturedRosterScopeAndFutureNeverCounts(){
  assertEquals(6,count(ask(1),"expected"));assertEquals(6,count(ask(2),"expected"));assertEquals(5,count(ask(6),"expected"));assertEquals(5,count(ask(7),"expected"));assertEquals(2,count(ask(4),"expected"));assertEquals(1,count(ask(5),"expected"));assertEquals(0,count(ask(3),"expected"));
  payloads.clear();var leader=ask(7);assertEquals(1,count(leader,"unmarked"));assertEquals(1,count(leader,"absent"));assertEquals(1,count(leader,"excused"));assertFalse(payloads.get(0).contains("合成乙\""));assertFalse(payloads.get(0).contains(f.other));assertFalse(payloads.get(0).contains("student_number"));verify(usage,atLeastOnce()).record(anyLong(),isNull(),any());
 }
 @Test void combinedAdminAndStudentHonorsPersonalQuestionsAndTheirFollowups(){
  f.db.update("UPDATE teaching_students SET user_id=1 WHERE id=?",f.own);
  interpretation.put("grouping","SUMMARY");
  interpretation.put("metric","ALL");
  var dates=request();
  var personal=new AttendanceAnswerService.Request("本周我的考勤情况",dates.from(),dates.to(),null);
  var own=service.ask(1,personal,null);
  assertEquals("STUDENT",own.query().view());
  assertEquals(2,count(own,"expected"));
  assertEquals(1,count(own,"absent"));

  interpretation.put("view","ADMIN");
  assertEquals("STUDENT",service.ask(1,personal,null).query().view());
  var followup=new AttendanceAnswerService.Request("那迟到呢",dates.from(),dates.to(),own.query());
  interpretation.put("view","AUTO");
  interpretation.put("metric","LATE");
  var continued=service.ask(1,followup,null);
  assertEquals("STUDENT",continued.query().view());
  assertEquals(2,count(continued,"expected"));
  var school=new AttendanceAnswerService.Request("全校本周的考勤",dates.from(),dates.to(),own.query());
  assertEquals("ADMIN",service.ask(1,school,null).query().view());

  doThrow(new IllegalStateException("synthetic model outage")).when(model).chatStructured(anyList(),any());
  var local=service.ask(1,followup,null);
  assertEquals("STUDENT",local.query().view());
  assertEquals(2,count(local,"expected"));
 }
 @Test void forgedViewAndUnapprovedOrDifferentSchoolCannotReadOthers(){
  interpretation.put("view","ADMIN");assertEquals(403,assertThrows(ResponseStatusException.class,()->ask(4)).getStatusCode().value());
  interpretation.put("view","SECRETARY");assertEquals(403,assertThrows(ResponseStatusException.class,()->ask(6)).getStatusCode().value());
  interpretation.put("view","AUTO");assertEquals(403,assertThrows(ResponseStatusException.class,()->ask(8)).getStatusCode().value());assertEquals(0,count(ask(9),"expected"));
  interpretation.put("student","B-1");assertEquals(400,assertThrows(ResponseStatusException.class,()->ask(7)).getStatusCode().value());
  interpretation.put("student","");interpretation.put("className","合成乙班");assertEquals(400,assertThrows(ResponseStatusException.class,()->ask(6)).getStatusCode().value());
 }
 @Test void publicAdmissionsQuestionsCanMentionAnotherSchoolWithoutReadingTeachingRecords(){
  interpretation = Map.of("domain", "OTHER", "newTopic", true);
  var reply = service.ask(4, new AttendanceAnswerService.Request(
      "中德应届本科生报外校可以选1250吗？外校明确要求去它那边考呢？", null, null, null), null);
  assertEquals("not_applicable", reply.mode());
  assertNull(reply.query());
  assertTrue(reply.facts().isEmpty());

  for (String question : List.of("查外校的考勤记录", "外校班级的学生名单", "报考外校并查那边学生的旷课记录")) {
   assertEquals(403, assertThrows(ResponseStatusException.class, () -> service.ask(4,
       new AttendanceAnswerService.Request(question, null, null, null), null)).getStatusCode().value());
  }
  verify(model, times(1)).chatStructured(anyList(), any());

  interpretation = Map.of("domain", "PERSONAL_SCHEDULE");
  assertEquals(403, assertThrows(ResponseStatusException.class, () -> service.ask(4,
      new AttendanceAnswerService.Request("他们外校的呢？", null, null, null), null)).getStatusCode().value());
 }
 @Test void semanticCheckInHandoffCarriesOnlyTheReadFocusAndDoesNotReplaceAnExplicitScope(){
  interpretation = Map.of("domain", "CLASS_CHECK_IN", "focus", "CURRENT");
  var deltas = new ArrayList<String>();
  var reply = service.ask(4, new AttendanceAnswerService.Request(
      "我刚让同学用手机打卡，想知道有多少同学提交了", null, null, null), deltas::add);
  assertEquals("class_check_in", reply.mode());
  assertEquals("", reply.answer());
  assertNull(reply.query());
  assertEquals(Map.of("focus","CURRENT"), reply.facts());
  assertTrue(deltas.isEmpty());

  interpretation = Map.of("domain", "CLASS_CHECK_IN", "focus", "PREVIOUS");
  reply = service.ask(4, new AttendanceAnswerService.Request("更早那一轮有几位提交", null, null,
      null, null, "READ", null, null, "CLASS_CHECK_IN"), null);
  assertEquals(Map.of("focus","PREVIOUS"), reply.facts());
  assertTrue(payloads.get(payloads.size()-1).contains("\"previousDomain\":\"CLASS_CHECK_IN\""));
  for (String scoped : List.of("昨天的扫码签到有几个人", "《示例一》和《示例二》分别有几个人签到", "全校今天扫码签到有几个人")) {
   assertEquals("clarification", service.ask(4, new AttendanceAnswerService.Request(scoped, null, null, null), null).mode());
  }
  reply = service.ask(4, new AttendanceAnswerService.Request("《计算机原理》上一轮算起来几个人用了手机打卡", null, null, null), null);
  assertEquals(Map.of("focus","PREVIOUS","courseName","计算机原理"),reply.facts());
  interpretation = Map.of("domain","CLASS_CHECK_IN","focus","PENDING","courseName","操作系统");
  reply = service.ask(4, new AttendanceAnswerService.Request("操作系统这堂课有哪几位还没登记", null, null, null), null);
  assertEquals(Map.of("focus","PENDING","courseName","操作系统"),reply.facts());
  assertEquals(502,assertThrows(ResponseStatusException.class,()->service.ask(4,new AttendanceAnswerService.Request(
      "数据结构这堂课有哪几位还没登记",null,null,null),null)).getStatusCode().value());
 }
 @Test void anExamFollowupWithoutAPrivatePlanCanReachItsPublicConversation(){
  interpretation = Map.of("clarification", "无法确定指哪类考试的座位号");
  String question = "那座位号去哪查？是现在就能看吗？我是选的本校1250。";
  var reply = service.ask(4, new AttendanceAnswerService.Request(question, null, null, null), null);
  assertEquals("not_applicable", reply.mode());
  assertNull(reply.query());
  assertTrue(reply.facts().isEmpty());

  var previous = new AttendanceAnswerService.Query("STUDENT", "", "", "", "", "SUMMARY", "ABSENT");
  assertEquals("clarification", service.ask(4,
      new AttendanceAnswerService.Request(question, null, null, previous), null).mode());
  assertEquals("clarification", service.ask(4,
      new AttendanceAnswerService.Request("那考场座位号和本班考勤记录呢？", null, null, null), null).mode());
 }
 @Test void aCompleteAcademicWeekQuestionLeavesPrivateContextBehindWithoutCallingTheModel() {
  var prior = new AttendanceAnswerService.Query("STUDENT", "", "", "", "", "SUMMARY", "ABSENT");
  var request = new AttendanceAnswerService.Request("我们学校现在是第几教学周？", null, null, prior, null,
      "READ", null, new AttendanceAnswerService.Period(LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 15), null), "ATTENDANCE");
  var reply = service.ask(4, request, null);
  assertEquals("not_applicable", reply.mode());
  assertTrue(reply.facts().isEmpty());
  verifyNoInteractions(model, usage);
 }
 @Test void explicitPublicQuestionsTransferWithoutUsingTheAttendancePlanner() {
  interpretation = Map.of("domain", "OTHER");
  var questions = List.of(
      "图书馆周末几点关门？",
      "宿舍暖气不热去哪报修？",
      "天津大学图书馆的开馆时间在哪查？",
      "天津的大学生居民医保缴费多少钱？",
      "我们天津中德的学生发烧咳嗽还有课，按学校秋冬季通知该怎么办？是哪天发的？",
      "那份通知规定统一隔离几天后才能复课吗？");
  var deltas = new ArrayList<String>();
  for (String question : questions) {
   var reply = service.ask(4, new AttendanceAnswerService.Request(question, null, null, null), deltas::add);
   assertEquals("not_applicable", reply.mode(), question);
   assertEquals("", reply.answer(), question);
   assertNull(reply.query(), question);
   assertTrue(reply.facts().isEmpty(), question);
   assertTrue(payloads.isEmpty(), question);
  }
  assertTrue(deltas.isEmpty());
  verifyNoInteractions(model, usage);
 }
 @Test void aPublicTopicCannotDisplaceAProtectedReadOrUnresolvedContinuation() {
  interpretation = Map.of("clarification", "请核对你要查询的记录");
  for (String question : List.of("图书馆几点关门，还有我这周旷了几次？",
      "校医务室周末几点开放？我的病假通过了吗？",
      "《图书馆管理》课今天在哪上课？")) {
   var reply = service.ask(4, new AttendanceAnswerService.Request(question, null, null, null), null);
   assertEquals("clarification", reply.mode(), question);
  }
  var prior = new AttendanceAnswerService.Query("STUDENT", "", "", "", "", "SUMMARY", "ABSENT");
  var continued = new AttendanceAnswerService.Request("那份通知规定的时间呢？", null, null, prior,
      null, "READ", null, null, "ATTENDANCE");
  assertEquals("clarification", service.ask(4, continued, null).mode());
  var scheduleCandidate = new AttendanceAnswerService.Request("图书馆几点关门？", null, null, null,
      null, "READ", null, null, null, true);
  assertEquals("not_applicable", service.ask(4, scheduleCandidate, null).mode());
  verify(model, times(5)).chatStructured(anyList(), any());
 }
 @Test void aSuppliedPublicNoticeNeedsNoAttendancePlannerAndCannotChangeAProtectedRequest() {
  String page = " https://jwc.tsguas.edu.cn/info/1887/5349.htm";
  var reply = service.ask(4, new AttendanceAnswerService.Request(
      "这份指南说第20周安排什么？" + page, null, null, null), null);
  assertEquals("not_applicable", reply.mode());
  assertTrue(reply.facts().isEmpty());
  verifyNoInteractions(model, usage);

  assertEquals(403, assertThrows(ResponseStatusException.class, () -> service.ask(4,
      new AttendanceAnswerService.Request("查外校学生的旷课记录" + page, null, null, null), null)).getStatusCode().value());
 }
 @Test void ambiguousFollowupUsesConversationOnlyWithoutTeachingContext(){
  interpretation = Map.of("clarification", "缺少记录类型");
  String question = "那我到底交没交，能帮我查个人记录吗？我要自己查的话从哪进去、点哪几下？";
  var deltas = new ArrayList<String>();
  var reply = service.ask(4, new AttendanceAnswerService.Request(question, null, null, null), deltas::add);
  assertEquals("not_applicable", reply.mode());
  assertTrue(reply.answer().isEmpty());
  assertNull(reply.clarification());
  assertNull(reply.query());
  assertTrue(reply.facts().isEmpty());
  assertTrue(deltas.isEmpty());

  var prior = new AttendanceAnswerService.Query("STUDENT", "", "", "", "", "SUMMARY", "ABSENT");
  assertEquals("clarification", service.ask(4,
      new AttendanceAnswerService.Request(question, null, null, prior), null).mode());
  assertEquals("clarification", service.ask(4,
      new AttendanceAnswerService.Request(question, request().from(), request().to(), null), null).mode());
  assertEquals("clarification", service.ask(4,
      new AttendanceAnswerService.Request(question, null, null, null, null, "READ", null, null, "PERSONAL_SCHEDULE"),
      null).mode());
  for (String protectedQuestion : List.of("能帮我查一下考勤记录吗？", "查某个学生的请假申请", "那份课表去哪查？")) {
   assertEquals("clarification", service.ask(4,
       new AttendanceAnswerService.Request(protectedQuestion, null, null, null), null).mode());
  }
 }
 @Test void tomorrowLeaveCountUsesFutureRequestsAndTheExplicitDateWithoutModelGuessing(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var corrections=f.context.getBean(AttendanceCorrectionService.class);
  String id=UUID.randomUUID().toString();
  corrections.request(4,f.future,new AttendanceCorrectionService.Request(id,0,"EXCUSED","合成未来请假","LEAVE","SICK"),LeaveEvidenceFixtures.files());
  LocalDate date=LocalDate.of(2026,11,11);
  var request=new AttendanceAnswerService.Request("明天的课有几个人请假？",date,date,null);
  var pending=service.ask(2,request,delta->{});
  assertEquals("facts",pending.mode());
  assertEquals("LEAVE_REQUESTS",pending.facts().get("type"));
  assertEquals(1,pending.facts().get("scheduledLessons"));
  assertEquals(Map.of("approved",0,"pending",1,"rejected",0),pending.facts().get("leaveCounts"));
  assertTrue(pending.answer().contains("11月11日"));
  assertTrue(pending.answer().contains("1 人待审批"));
  assertFalse(pending.answer().contains("今天"));
  var preview=corrections.reviewPreview(6,f.future,"COUNSELOR",id);
  corrections.review(6,f.future,id,new AttendanceCorrectionService.Review(preview.lessonRevision(),true,"同意","COUNSELOR"));
  var approved=service.ask(2,request,null);
  assertEquals(Map.of("approved",1,"pending",0,"rejected",0),approved.facts().get("leaveCounts"));
  assertTrue(approved.answer().contains("1 人已获批"));
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }

 @Test void exhaustedPlannerStillHandsUnscopedCampusQuestionsToThePublicAssistant() {
  doThrow(new AiQuotaExceededException(AiQuotaExceededException.Scope.SITE_DAY))
      .when(model).chatStructured(anyList(), any());
  for (long actor : List.of(4L, 8L)) {
   var deltas = new ArrayList<String>();
   var answer = service.ask(actor, new AttendanceAnswerService.Request("那9月24日是给谁的？", null, null, null), deltas::add);
   assertEquals("not_applicable", answer.mode());
   assertEquals("", answer.answer());
   assertNull(answer.query());
   assertNull(answer.clarification());
   assertTrue(answer.facts().isEmpty());
   assertTrue(deltas.isEmpty());
  }
  var denied = assertThrows(ResponseStatusException.class, () -> service.ask(8,
      new AttendanceAnswerService.Request("查我的考勤记录", null, null, null), null));
  assertEquals(403, denied.getStatusCode().value());
  var schedule = service.ask(8, new AttendanceAnswerService.Request("今天有课吗？", null, null, null), null);
  assertEquals("clarification", schedule.mode());
  assertNull(schedule.query());
  assertTrue(schedule.facts().isEmpty());
 }

 @Test void unavailablePlannerRetainsThePreviouslyVerifiedDateAndTargetsWhenOnlyTheMetricChanges() {
  doThrow(new IllegalStateException("synthetic temporary provider failure")).when(model).chatStructured(anyList(), any());
  f.set(f.lesson, f.own, "ABSENT");
  var day = LocalDate.of(2026, 11, 4);
  var prior = new AttendanceAnswerService.Query("SECRETARY", "合成甲班", "合成甲", "合成用户2",
      "合成合班课程", "SUMMARY", "LATE");
  var previousPeriod = new AttendanceAnswerService.Period(day, day, "合成学期");
  var request = new AttendanceAnswerService.Request("那旷课的呢？", null, null, prior, null,
      "READ", null, previousPeriod, "ATTENDANCE");

  var result = service.ask(7, request, null);

  assertEquals("facts", result.mode());
  assertEquals(prior.className(), result.query().className());
  assertEquals(prior.student(), result.query().student());
  assertEquals(prior.teacher(), result.query().teacher());
  assertEquals(prior.course(), result.query().course());
  assertEquals("ABSENT", result.query().metric());
  assertEquals(day.toString(), result.facts().get("from"));
  assertEquals(day.toString(), result.facts().get("to"));
  assertEquals(previousPeriod.semester(), result.facts().get("semester"));
  assertEquals(1, count(result, "absent"));
 }

 @Test void personalScheduleFallbackKeepsFirstReadAndFollowupOutsideAttendanceWhenThePlannerIsUnavailable() {
  var today = LocalDate.of(2026, 11, 4);
  var prior = new AttendanceAnswerService.Period(today, today, null);
  var requests = List.of(
      new AttendanceAnswerService.Request("今儿有啥课",null,null,null,null,"READ",null,null,null,true),
      new AttendanceAnswerService.Request("那明天呢",null,null,null,null,"READ",null,prior,"PERSONAL_SCHEDULE",true),
      new AttendanceAnswerService.Request("这节在哪上",null,null,null,null,"READ",null,prior,"PERSONAL_SCHEDULE",true),
      new AttendanceAnswerService.Request("明天我教的课",null,null,null,null,"READ",null,null,null,true));
  for(var failure : List.of(new AiQuotaExceededException(AiQuotaExceededException.Scope.SITE_DAY),
                            new IllegalStateException("synthetic provider unavailable"))) {
   doThrow(failure).when(model).chatStructured(anyList(),any());
   for (var request : requests) {
    var deltas = new ArrayList<String>();
    var result = service.ask(8,request,deltas::add);
    assertEquals("personal_schedule_direct",result.mode());
    assertEquals("",result.answer());
    assertNull(result.query());
    assertNull(result.clarification());
    assertTrue(result.facts().isEmpty());
    assertTrue(deltas.isEmpty());
   }
  }
 }

 @Test void scheduleCandidateCannotDivertProtectedAttendanceOrFixedScope() {
  doThrow(new AiQuotaExceededException(AiQuotaExceededException.Scope.ACCOUNT_DAY))
      .when(model).chatStructured(anyList(),any());
  var day = LocalDate.of(2026, 11, 4);
  var attendance = new AttendanceAnswerService.Request("查我的考勤记录",null,null,null,null,"READ",null,null,null,true);
  var denial = assertThrows(ResponseStatusException.class,()->service.ask(8,attendance,null));
  assertEquals(403,denial.getStatusCode().value());
  var explicit = new AttendanceAnswerService.Request("今天有课吗",day,day,null,null,"READ",null,null,null,true);
  assertNotEquals("personal_schedule_direct",service.ask(4,explicit,null).mode());
  var statistics = new AttendanceAnswerService.StatisticsScope("SECRETARY",day,day,null,null,null,null);
  var fixed = new AttendanceAnswerService.Request("今天有课吗",null,null,null,null,"READ",statistics,null,null,true);
  assertNotEquals("personal_schedule_direct",service.ask(7,fixed,null).mode());
 }

 @Test void exhaustedPlannerCanMoveToYesterdayAndStillKeepTheAuthorizedClass() {
  doThrow(new AiQuotaExceededException(AiQuotaExceededException.Scope.ACCOUNT_DAY))
      .when(model).chatStructured(anyList(), any());
  var today = LocalDate.of(2026, 11, 4);
  var prior = new AttendanceAnswerService.Query("SECRETARY", "合成甲班", "", "", "", "SUMMARY", "ABSENT");
  var request = new AttendanceAnswerService.Request("那昨天呢？", null, null, prior, null, "READ", null,
      new AttendanceAnswerService.Period(today, today, "合成学期"), "ATTENDANCE");

  var answer = service.ask(7, request, null);

  assertEquals("facts", answer.mode());
  assertEquals("合成甲班", answer.query().className());
  assertEquals("2026-11-03", answer.facts().get("from"));
  assertEquals("2026-11-03", answer.facts().get("to"));
  assertEquals(1, count(answer, "absent"));
 }

 @Test void exhaustedPlannerKeepsTheFixedStatisticsPageScopeAndRejectsAnExplicitOutsideDate() {
  doThrow(new AiQuotaExceededException(AiQuotaExceededException.Scope.SITE_MONTH))
      .when(model).chatStructured(anyList(), any());
  f.set(f.lesson, f.own, "ABSENT");
  var day = LocalDate.of(2026, 11, 4);
  var scope = new AttendanceAnswerService.StatisticsScope("SECRETARY", day, day, f.classA, f.lesson, null, null);

  var dayReply = service.ask(7, new AttendanceAnswerService.Request("有几个人旷课？", null, null, null,
      "", "READ", scope), null);

  assertEquals("facts", dayReply.mode());
  assertEquals(day.toString(), dayReply.facts().get("from"));
  assertEquals(day.toString(), dayReply.facts().get("to"));
  assertEquals(1, count(dayReply, "absent"));
  var denied = assertThrows(ResponseStatusException.class, () -> service.ask(7,
      new AttendanceAnswerService.Request("那昨天呢？", null, null, dayReply.query(), "", "READ", scope,
          new AttendanceAnswerService.Period(day, day, ""), "ATTENDANCE"), null));
  assertEquals(400, denied.getStatusCode().value());
 }
 @Test void majorStatisticsKeepsTheSameClassesDatesAndHoursAcrossBothPlanners() {
  f.db.update("UPDATE teaching_classes SET name=? WHERE id=?", "25物联网工程(本)1班", f.classA);
  f.db.update("UPDATE teaching_classes SET name=?,college=? WHERE id=?", "25物联网工程(本)2班", "合成甲学院", f.classB);
  f.db.update("INSERT INTO teaching_grants VALUES(1,7,'SECRETARY',?)", "CLASS:"+f.classB);
  String unrelated=UUID.randomUUID().toString();
  f.teaching.createClass(1,new TeachingService.ClassInput(unrelated,"合成甲学院","25软件工程(本)1班",
      List.of(new TeachingService.Member("M-1","合成软件学生",null))));
  String outside=f.db.queryForObject("SELECT id FROM teaching_students WHERE student_number='M-1'",String.class);
  String outsideCourse=UUID.randomUUID().toString();
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(
      outsideCourse,unrelated,2L,"合成软件课","合成学期",LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(9),"合成教室"),
      "合成软件班",List.of(outside)));
  f.set(f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,outsideCourse),outside,"ABSENT");
  var from=LocalDate.of(2026,9,7);
  var to=LocalDate.of(2026,12,14);
  var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,null,null,null,null,"合成学期",null,false,f.classA);
  var request=new AttendanceAnswerService.Request("有几次旷课？",null,null,null,null,"READ",scope);
  interpretation.put("grouping","SUMMARY");
  var modelAnswer=service.ask(7,request,null);
  assertEquals(6,count(modelAnswer,"expected"));
  assertEquals(2,count(modelAnswer,"absent"));
  assertEquals(f.classA,modelAnswer.facts().get("majorClassId"));
  assertEquals("合成学期",modelAnswer.facts().get("semester"));
  assertFalse(payloads.get(0).contains(f.classA));

  interpretation.put("student","合成软件学生");
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,request,null)).getStatusCode().value());
  interpretation.put("student","");
  interpretation.put("className","25软件工程(本)1班");
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,request,null)).getStatusCode().value());

  doThrow(new AiQuotaExceededException(AiQuotaExceededException.Scope.ACCOUNT_DAY)).when(model).chatStructured(anyList(),any());
  var local=service.ask(7,request,null);
  assertEquals(6,count(local,"expected"));
  assertEquals(2,count(local,"absent"));
  assertEquals(f.classA,local.facts().get("majorClassId"));
  assertEquals(from.toString(),local.facts().get("from"));
  assertEquals(to.toString(),local.facts().get("to"));
  var hours=service.ask(7,new AttendanceAnswerService.Request("谁旷课至少1课时？",null,null,null,null,"READ",scope),null);
  assertEquals("ABSENCE_REPORT",hours.facts().get("type"));
  assertEquals(f.classA,hours.facts().get("majorClassId"));
  assertEquals(2,count(hours,"students"));
  assertFalse(hours.answer().contains("合成软件学生"));
 }
 @Test void unavailablePlannerKeepsAbbreviatedWeekAndExplicitMonthInsteadOfReturningCurrentTermFacts() {
  doThrow(new AiQuotaExceededException(AiQuotaExceededException.Scope.ACCOUNT_DAY)).when(model).chatStructured(anyList(),any());
  f.set(f.lesson,f.own,"ABSENT");
  var week=service.ask(7,new AttendanceAnswerService.Request("我负责学院上周三到周五谁旷课",null,null,null),null);
  assertEquals("facts",week.mode());assertEquals("2026-10-28",week.facts().get("from"));assertEquals("2026-10-30",week.facts().get("to"));
  assertEquals(0,count(week,"absent"));
  var month=service.ask(4,new AttendanceAnswerService.Request("我11月旷课几次",null,null,null),null);
  assertEquals("facts",month.mode());assertEquals("2026-11-01",month.facts().get("from"));assertEquals("2026-11-30",month.facts().get("to"));
  assertEquals("STUDENT",month.query().view());
 }
 @Test void aDateBetweenTheOwnerPronounAndRecordTypeCannotTurnPersonalQuestionsIntoCollegeReads() {
  doThrow(new AiQuotaExceededException(AiQuotaExceededException.Scope.ACCOUNT_DAY)).when(model).chatStructured(anyList(),any());
  var denied=assertThrows(ResponseStatusException.class,()->service.ask(7,new AttendanceAnswerService.Request("我11月的考勤",null,null,null),null));
  assertEquals(403,denied.getStatusCode().value());
 }
 @Test void questionsCanSelectStudentTeacherCourseAndEveryBreakdown(){
  for(String group:List.of("SUMMARY","CLASSES","STUDENTS","TEACHERS","LESSONS","TREND")){interpretation.put("grouping",group);var r=ask(7);assertEquals("facts",r.mode());assertNotNull(r.facts().get("rows"));}
  interpretation.put("student","A-1");assertEquals(2,count(ask(7),"expected"));interpretation.put("student","");interpretation.put("teacher","合成用户2");assertEquals(5,count(ask(7),"expected"));
  interpretation.put("course","合班课程");assertEquals(3,count(ask(7),"expected"));interpretation.put("course","% OR 1=1");interpretation.put("teacher","");assertEquals(0,count(ask(7),"expected"));
 }
 @Test void statisticsRequestsKeepTheExactViewDatesAndSelectedRecord(){
  var from=LocalDate.of(2026,11,2);var to=LocalDate.of(2026,11,8);var day=LocalDate.of(2026,11,4);
  var selected=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,f.classA,f.lesson,f.own,"account:2");
  var request=new AttendanceAnswerService.Request("这节课缺勤几次？",day,day,null,"","READ",selected);
  var answer=service.ask(7,request,x->{});
  assertEquals("SECRETARY",answer.query().view());
  assertEquals(1,count(answer,"expected"));
  assertEquals(day.toString(),answer.facts().get("from"));
  assertFalse(payloads.get(0).contains(f.own));
  assertFalse(payloads.get(0).contains(f.lesson));
  interpretation.put("student","合成未注册");
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,request,null)).getStatusCode().value());
  interpretation.put("student","");
  interpretation.put("view","ADMIN");
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,request,null)).getStatusCode().value());
 }
 @Test void customAbsenceThresholdsUseConfirmedHoursAndPreserveTheStatisticsCourse(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  f.set(f.lesson,f.own,"ABSENT");
  var from=LocalDate.of(2026,11,3);var to=LocalDate.of(2026,11,11);
  var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,f.classA,null,null,null,"合成学期",f.course);
  interpretation.put("metric","ALL"); // Only the server decides the comparator and units.
  var minimum=new AttendanceAnswerService.Request("谁累计至少二课时旷课？",from,to,null,"合成学期","READ",scope);
  var result=service.ask(7,minimum,null);
  assertEquals("ABSENCE_REPORT",result.facts().get("type"));
  assertEquals(1,count(result,"students"));
  assertTrue(result.answer().contains("合成甲"));
  assertFalse(result.answer().contains("合成乙"));
  assertTrue(payloads.stream().noneMatch(payload->payload.contains(f.course)));
  var strict=new AttendanceAnswerService.Request("谁旷课超过2课时？",from,to,null,"合成学期","READ",scope);
  assertEquals(0,count(service.ask(7,strict,null),"students"));
  var ratio=new AttendanceAnswerService.Request("谁旷课超1/3？",from,to,null,"合成学期","READ",scope);
  assertTrue(service.ask(7,ratio,null).answer().contains("2 / 4 课时"));
 }
 @Test void statisticsRequestsRejectOutOfRangeAndUnauthorizedTargetsBeforeModelUse(){
  var from=LocalDate.of(2026,11,2);var to=LocalDate.of(2026,11,8);
  var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,f.classA,null,null,null);
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,new AttendanceAnswerService.Request(
    "查更早的一天",from.minusDays(1),to,null,"","READ",scope),null)).getStatusCode().value());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(4,new AttendanceAnswerService.Request(
    "查学院",from,to,null,"","READ",scope),null)).getStatusCode().value());
  var other=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,f.classB,null,null,null);
  assertEquals(404,assertThrows(ResponseStatusException.class,()->service.ask(7,new AttendanceAnswerService.Request(
    "查这个班",from,to,null,"","READ",other),null)).getStatusCode().value());
  verifyNoInteractions(model);
 }
 @Test void statisticsQuestionsDefaultToTheTermWithoutWideningThePageClassOrStudent(){
  var day=LocalDate.of(2026,11,4);
  var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",day,day,f.classA,null,f.own,null,null,null,true);
  var answer=service.ask(7,new AttendanceAnswerService.Request("缺勤多少次？",null,null,null,"","READ",scope),null);
  assertEquals("合成学期",answer.facts().get("semester"));
  assertEquals("2026-11-03",answer.facts().get("from"));
  assertEquals("2026-11-11",answer.facts().get("to"));
  assertEquals(1,count(answer,"absent"));
  assertEquals(2,count(answer,"expected"));
  var ranked=service.ask(7,new AttendanceAnswerService.Request("缺勤人次最多的是谁？",null,null,null,"CURRENT","READ",scope),null);
  assertEquals("STUDENTS",ranked.query().grouping());
  assertTrue(ranked.answer().contains("合成甲"));
  var earlier=day.minusDays(1);
  var dated=service.ask(7,new AttendanceAnswerService.Request("昨天缺勤几次？",earlier,earlier,null,"","READ",scope),null);
  assertEquals(1,count(dated,"expected"));
  assertEquals(earlier.toString(),dated.facts().get("to"));
  var other=new AttendanceAnswerService.StatisticsScope("SECRETARY",day,day,f.classB,null,f.other,null,null,null,true);
  assertEquals(404,assertThrows(ResponseStatusException.class,()->service.ask(7,new AttendanceAnswerService.Request(
      "缺勤多少次？",null,null,null,"CURRENT","READ",other),null)).getStatusCode().value());
 }
 @Test void teacherSpokenRatioUsesTheCurrentSemesterAndDistinguishesReachedFromExceeded(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  f.set(f.past,f.own,"ON_TIME");
  f.set(f.lesson,f.other,"ON_TIME");
  String course=UUID.randomUUID().toString();
  var input=new TeachingService.CourseInput(course,f.classA,2L,"合成三分之一课程","合成学期",LocalDate.of(2026,9,7),
      2,"08:30","10:05",List.of(7,8,9),"合成教室");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(input,"合成甲班",List.of(f.own)));
  var lesson=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at LIMIT 1",String.class,course);
  f.set(lesson,f.own,"ABSENT");
  var reached=service.ask(2,new AttendanceAnswerService.Request("我的课有人旷了三分之一了吗",null,null,null),null);
  assertEquals("合成学期",reached.facts().get("semester"));
  assertEquals("TEACHER",reached.query().view());
  assertTrue(reached.answer().contains("达到计划课时的 1/3"));
  assertTrue(reached.answer().contains("合成三分之一课程 · 2 / 6 课时"));
  var exceeded=service.ask(2,new AttendanceAnswerService.Request("我的课有人旷课超过三分之一了吗",null,null,null,"CURRENT"),null);
  assertEquals(0,count(exceeded,"students"));
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(4,new AttendanceAnswerService.Request(
      "我的课有人旷了三分之一了吗",null,null,null,"CURRENT"),null)).getStatusCode().value());
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void statisticsRateRankingUsesThePercentageAndRechecksAuthorizationBeforePublishing(){
  f.set(f.lesson,f.own,"ABSENT");
  var from=LocalDate.of(2026,11,2);var to=LocalDate.of(2026,11,8);
  interpretation.put("grouping","CLASSES");interpretation.put("metric","ABSENCE_RATE");
  var adminScope=new AttendanceAnswerService.StatisticsScope("ADMIN",from,to,null,null,null,null);
  var answer=service.ask(1,new AttendanceAnswerService.Request("哪个班缺勤率最高？",from,to,null,"","READ",adminScope),null);
  @SuppressWarnings("unchecked") var rows=(List<Map<String,Object>>)answer.facts().get("rows");
  assertEquals("合成乙班",rows.get(0).get("label"));
  assertEquals(100.0,rows.get(0).get("value"));
  assertEquals(1L,rows.get(0).get("absent"));
  assertEquals(2L,rows.get(1).get("absent"));
  var scope=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,f.classA,null,null,null);
  var request=new AttendanceAnswerService.Request("这个班缺勤率多少？",from,to,null,"","READ",scope);
  during=()->f.db.update("DELETE FROM teaching_grants WHERE user_id=7");
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(7,request,x->{})).getStatusCode().value());
 }
 @Test void authorizedDirectoryAndCalendarUseTypedFactsWithFutureCoursesAndNoPublicFallback(){
  interpretation.put("records","DIRECTORY");interpretation.put("grouping","STUDENTS");interpretation.put("metric","ALL");
  var directory=ask(7);assertEquals("DIRECTORY",directory.facts().get("type"));assertEquals(3,((Number)directory.facts().get("rowTotal")).intValue());assertFalse(payloads.get(0).contains(f.own));
  interpretation.put("records","CALENDAR");interpretation.put("grouping","LESSONS");var calendar=service.ask(7,new AttendanceAnswerService.Request("我负责学院本学期有哪些课",null,null,null,"CURRENT"),x->{});assertEquals(3,((Number)calendar.facts().get("rowTotal")).intValue());assertTrue(calendar.facts().get("rows").toString().contains("2026-11-11"));
  var fallback=ask(7);
  assertEquals("facts",fallback.mode());
  assertTrue(fallback.answer().startsWith("查到 "+fallback.facts().get("rowTotal")+" 次课。"));
  assertFalse(fallback.answer().contains("人次"));
 }
 @Test void directoryAndCalendarRevalidateChangedDataAndGrantsBeforePublishing(){
  interpretation.put("records","DIRECTORY");interpretation.put("grouping","STUDENTS");during=()->f.db.update("DELETE FROM teaching_grants WHERE user_id=7");assertEquals(403,assertThrows(ResponseStatusException.class,()->ask(7)).getStatusCode().value());
  during=()->f.db.update("UPDATE teaching_courses SET room='变更教室' WHERE id=?",f.course);interpretation.put("records","CALENDAR");assertEquals(409,assertThrows(ResponseStatusException.class,()->ask(6)).getStatusCode().value());
 }
 @Test void onlyVerifiedConclusionsAreEmittedAndDatabaseRowsNeverReachTheModel(){
  var deltas=new ArrayList<String>();
  var previous=new AttendanceAnswerService.Query("AUTO","","敏感历史姓名","", "", "STUDENTS", "ABSENT");
  var response=service.ask(7,new AttendanceAnswerService.Request("查这一周缺勤",request().from(),request().to(),previous),deltas::add);
  assertEquals(List.of(response.answer()),deltas);
  assertTrue(response.answer().startsWith("缺勤 1 人次。"));
  assertEquals(1,payloads.size());
  assertFalse(payloads.get(0).contains("DATABASE_FACTS"));
  assertFalse(payloads.get(0).contains("敏感历史姓名"));
  verify(model,never()).streamChat(anyList(),any(),any());
  interpretation.clear();
  interpretation.put("clarification","[核对结果](https://example.invalid/) 有 999 人缺勤");
  deltas.clear();
  var clarification=service.ask(7,new AttendanceAnswerService.Request("不清楚哪个班的那位同学到底有没有旷课？",request().from(),request().to(),null),deltas::add);
  assertEquals("clarification",clarification.mode());
  assertFalse(clarification.answer().contains("https://"));
  assertFalse(clarification.answer().contains("999"));
  assertTrue(deltas.isEmpty());
 }
 @Test void colloquialPersonalAndTeacherReadsUseDifferentGrantsWithoutTheModel(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  f.db.update("UPDATE teaching_students SET user_id=2 WHERE id=?",f.unregistered);
  f.set(f.past,f.unregistered,"ABSENT");
  var from=request().from();var to=request().to();
  var own=service.ask(2,new AttendanceAnswerService.Request("我本周翘了几节课？",from,to,null),null);
  assertEquals("STUDENT",own.query().view());
  assertEquals(1,count(own,"absent"));
  var taught=service.ask(2,new AttendanceAnswerService.Request("我教的课本周谁没来上课？",from,to,null),null);
  assertEquals("TEACHER",taught.query().view());
  assertEquals(3,count(taught,"absent"));
  var roster=service.ask(2,new AttendanceAnswerService.Request("我教的班本周有哪些学生？",from,to,null),null);
  assertEquals("DIRECTORY",roster.facts().get("type"));
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(7,
      new AttendanceAnswerService.Request("全校谁旷课最多？",from,to,null),null)).getStatusCode().value());
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void knownReadSurvivesProviderFailureAndKeepsUnknownTargetsUnresolved(){
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var result=ask(7);
  assertEquals("facts",result.mode());
  assertEquals("ABSENT",result.query().metric());
  assertEquals("STUDENTS",result.query().grouping());
  assertEquals(1,count(result,"absent"));
  var specific=new AttendanceAnswerService.Request("合成未知班今天的考勤",request().from(),request().to(),null);
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,specific,null)).getStatusCode().value());
 }
 @Test void comparisonAndRankingUseActualColumnsAndKeepGroupsWithZeroOfOneStatus(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  f.set(f.lesson,f.other,"LATE");
  var from=request().from();var to=request().to();
  var result=service.ask(1,new AttendanceAnswerService.Request("各班旷课和迟到，按迟到从高到低排，前1名",from,to,null),null);
  assertEquals("CLASSES",result.query().grouping());
  assertEquals("LATE",result.query().metric());
  assertEquals(List.of("ABSENT","LATE"),result.facts().get("metrics"));
  assertTrue(result.answer().startsWith("合成乙班 · 迟到 1 人次"));
  assertTrue(result.answer().contains("缺勤 0 人次，迟到 1 人次"));
  assertTrue(result.answer().contains("显示前 1 项，共 2 项"));
  var low=service.ask(1,new AttendanceAnswerService.Request("哪个班旷课最少？",from,to,null),null);
  assertTrue(low.answer().startsWith("合成乙班 · 缺勤 0 人次"));
  var courseResult=service.ask(2,new AttendanceAnswerService.Request("哪门课迟到最多？",from,to,null),null);
  assertEquals("COURSES",courseResult.query().grouping());
  assertTrue(courseResult.answer().startsWith("合成合班课程"));
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void leaveStatusFollowupUsesSameScopedRequests(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var corrections=f.context.getBean(AttendanceCorrectionService.class);
  corrections.request(4,f.lesson,new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),0,"EXCUSED","合成待审批","LEAVE","SICK"),LeaveEvidenceFixtures.files());
  var from=request().from();var to=request().to();
  var first=service.ask(4,new AttendanceAnswerService.Request("我请的假通过了吗？",from,to,null),null);
  assertEquals("LEAVE_REQUESTS",first.query().records());
  assertTrue(first.answer().contains("待审批"));
  var followup=service.ask(4,new AttendanceAnswerService.Request("批了没？",from,to,first.query()),null);
  assertEquals(first.query(),followup.query());
  assertEquals(first.answer(),followup.answer());
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void countsDistinctStudentsAndRanksByActualHoursWhenAsked(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  f.set(f.lesson,f.own,"ABSENT");
  var from=request().from();var to=request().to();
  var people=service.ask(7,new AttendanceAnswerService.Request("我负责学院本周有几个人没来上课？",from,to,null),null);
  assertEquals(1,count(people,"absent"));
  assertEquals("人数（去重）",people.facts().get("unit"));
  assertTrue(people.answer().startsWith("缺勤 1 人。"));
  var hours=service.ask(2,new AttendanceAnswerService.Request("本周谁旷课的课时最多？",from,to,null),null);
  assertEquals("ABSENCE_REPORT",hours.facts().get("type"));
  assertEquals("合成甲 · 已确认旷课 4 课时",hours.facts().get("headline"));
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void secretaryCanNameClassThenStudentThenSwitchTeacherWithoutTheModel(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var from=request().from();var to=request().to();
  var clazz=service.ask(7,new AttendanceAnswerService.Request("合成甲班本周有几个人缺勤？",from,to,null),null);
  assertEquals("合成甲班",clazz.query().className());
  assertEquals(1,count(clazz,"absent"));
  var student=service.ask(7,new AttendanceAnswerService.Request("那只看合成甲同学呢？",from,to,clazz.query()),null);
  assertEquals("合成甲",student.query().student());
  assertEquals("合成甲班",student.query().className());
  assertEquals(1,count(student,"expected"));
  assertEquals("人数（去重）",student.facts().get("unit"));
  var teacher=service.ask(7,new AttendanceAnswerService.Request("那换合成用户2老师呢？",from,to,student.query()),null);
  assertEquals("合成用户2",teacher.query().teacher());
  assertEquals("",teacher.query().student());
  assertEquals("",teacher.query().className());
  assertEquals(3,count(teacher,"expected"));
  var occurrences=service.ask(7,new AttendanceAnswerService.Request("那缺勤几人次？",from,to,teacher.query()),null);
  assertEquals(5,count(occurrences,"expected"));
  assertEquals("学生课次人次",occurrences.facts().get("unit"));
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void authorizedNamesCanResolveOutsideTheRequestedDateButCannotEscapePinnedScope(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var day=LocalDate.of(2026,11,6);
  var empty=service.ask(7,new AttendanceAnswerService.Request("查下合成用户2老师的考勤",day,day,null),null);
  assertEquals("facts",empty.mode());assertEquals(0,count(empty,"expected"));
  assertEquals("合成用户2",((Map<?,?>)empty.facts().get("filters")).get("teacher"));
  var from=request().from();var to=request().to();
  var scoped=new AttendanceAnswerService.StatisticsScope("ADMIN",from,to,f.classA,f.lesson,f.own,"account:2");
  var request=new AttendanceAnswerService.Request("学号A-2的迟到记录",from,to,null,"","READ",scoped);
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(1,request,null)).getStatusCode().value());
 }
 @Test void plainMetricNameAndStudentDetailFollowupsKeepTheScopedFactsWithoutTheModel(){
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var from=request().from();var to=request().to();
  var clazz=service.ask(7,new AttendanceAnswerService.Request("合成甲班本周有几个人缺勤？",from,to,null),null);
  for(String text:List.of("他们是谁？","具体哪些学生？","这几个学生的名字")){
   var detail=service.ask(7,new AttendanceAnswerService.Request(text,from,to,clazz.query()),null);
   assertEquals("STUDENTS",detail.query().grouping(),text);
   assertEquals("合成甲班",detail.query().className(),text);
   assertEquals(1,count(detail,"absent"),text);
  }
  var student=service.ask(7,new AttendanceAnswerService.Request("合成甲呢？",from,to,clazz.query()),null);
  assertEquals("合成甲",student.query().student());
  f.set(f.lesson,f.own,"LATE");
  var late=service.ask(7,new AttendanceAnswerService.Request("迟到呢？",from,to,student.query()),null);
  assertEquals(student.query().student(),late.query().student());
  assertEquals("LATE",late.query().metric());assertEquals(1,count(late,"late"));
  var absent=service.ask(7,new AttendanceAnswerService.Request("旷课的呢？",from,to,late.query()),null);
  assertEquals(student.query().student(),absent.query().student());assertEquals(1,count(absent,"absent"));
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,
      new AttendanceAnswerService.Request("那只看学号B-1",from,to,student.query()),null)).getStatusCode().value());
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void wideningConversationClearsOldTargetsButCannotWidenTheRoleOrPinnedStatistics(){
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var from=request().from();var to=request().to();
  var previous=new AttendanceAnswerService.Query("SECRETARY","合成甲班","合成甲","合成用户2","合成合班课程","STUDENTS","ABSENT");
  for(String text:List.of("再查全院考勤","那全院呢？","只看全部班级","再查所有班级")){
   var result=service.ask(7,new AttendanceAnswerService.Request(text,from,to,previous),null);
   assertEquals(List.of("","","",""),List.of(result.query().className(),result.query().student(),result.query().teacher(),result.query().course()),text);
   assertEquals("SECRETARY",result.query().view(),text);
   assertEquals(5,count(result,"expected"),text); // Other-college records remain outside this role.
   assertEquals(1,count(result,"absent"),text);
  }
  var fixed=new AttendanceAnswerService.StatisticsScope("SECRETARY",from,to,f.classA,f.lesson,f.own,"account:2");
  var pinned=service.ask(7,new AttendanceAnswerService.Request("再查全院考勤",from,to,previous,"","READ",fixed),null);
  assertEquals("",pinned.query().student());assertEquals(1,count(pinned,"expected"));assertEquals(0,count(pinned,"absent"));
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(7,
      new AttendanceAnswerService.Request("再查全校考勤",from,to,previous),null)).getStatusCode().value());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(4,
      new AttendanceAnswerService.Request("再查全院考勤",from,to,previous),null)).getStatusCode().value());
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void namedTeacherCalendarReadsUseCapturedCoursesForEachRoleWithoutTheModel(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var from=request().from();var to=LocalDate.of(2026,11,15);
  for(long actor:List.of(2L,4L,6L,7L))for(String question:List.of("合成用户2老师有哪些课？","合成用户2老师教哪些课？","合成用户2老师有哪些课程？","合成用户2老师的课程表")){
   var result=service.ask(actor,new AttendanceAnswerService.Request(question,from,to,null),null);
   assertEquals("CALENDAR",result.facts().get("type"),actor+":"+question);
   assertEquals("LESSONS",result.query().grouping(),question);
   assertEquals("合成用户2",result.query().teacher(),question);
   var rows=(List<?>)result.facts().get("rows");assertFalse(rows.isEmpty(),question);
   assertFalse(result.answer().contains("合成未开课程"));
  }
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
  interpretation.put("teacher","合成用户3");interpretation.put("records","CALENDAR");interpretation.put("grouping","LESSONS");interpretation.put("metric","ALL");
  doAnswer(call->result(f.json.writeValueAsString(canonicalPlan(interpretation)))).when(model).chatStructured(anyList(),any());
  var denied=service.ask(7,new AttendanceAnswerService.Request("合成用户3老师有哪些课？",from,to,null),null);
  assertEquals("CALENDAR",denied.facts().get("type"));
  assertTrue(((List<?>)denied.facts().get("rows")).isEmpty());
  assertFalse(denied.answer().contains("合成未开课程"));
 }
 @Test void barePeopleReferencesAskBeforeRunningThePreviousQuery(){
  interpretation.put("className","合成甲班");
  var first=ask(7);
  assertNotNull(first.query());
  int priorCalls=payloads.size();
  during=()->fail("Unresolved reference must not read attendance");
  for(String question:List.of("那几个人呢？","这几位同学呢","他们呢？")){
   var result=service.ask(7,new AttendanceAnswerService.Request(question,request().from(),request().to(),first.query()),null);
   assertEquals("clarification",result.mode());
   assertTrue(result.answer().contains("哪几位同学"));
   assertNull(result.query());
   assertTrue(result.facts().isEmpty());
  }
  assertEquals(priorCalls,payloads.size());
  during=null;
  var confirmed=service.ask(7,new AttendanceAnswerService.Request("列出刚才符合条件的学生",request().from(),request().to(),first.query()),null);
  assertEquals(first.query(),confirmed.query());
  assertEquals(first.facts().get("filters"),confirmed.facts().get("filters"));
 }
 @Test void detailsFollowupsPreserveCombinedTargetsAndLongSemesterDates(){
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var from=LocalDate.of(2026,9,7);var to=LocalDate.of(2026,11,15);
  var previous=new AttendanceAnswerService.Query("SECRETARY","合成甲班","合成甲","合成用户2","合成合班课程","SUMMARY","ABSENT");
  var result=service.ask(7,new AttendanceAnswerService.Request("那明细呢",from,to,previous,"合成学期"),null);
  var query=result.query();
  assertEquals("LESSONS",query.grouping());
  assertEquals(List.of(previous.view(),previous.className(),previous.student(),previous.teacher(),previous.course(),previous.metric(),previous.leaveType(),previous.records(),previous.requestState()),
      List.of(query.view(),query.className(),query.student(),query.teacher(),query.course(),query.metric(),query.leaveType(),query.records(),query.requestState()));
  assertEquals(from.toString(),result.facts().get("from"));assertEquals(to.toString(),result.facts().get("to"));assertEquals("合成学期",result.facts().get("semester"));
  assertEquals(Map.of("class","合成甲班","student","合成甲","teacher","合成用户2","course","合成合班课程","leaveType","ALL"),result.facts().get("filters"));
  assertEquals(1,count(result,"expected"));
  f.set(f.lesson,f.own,"ABSENT");
  var criteria=new AttendanceRegisterService.AbsenceCriteria(2,null,false,false);
  var absence=new AttendanceAnswerService.Query(previous.view(),previous.className(),previous.student(),previous.teacher(),previous.course(),"STUDENTS","ABSENT","ALL","ABSENCE_REPORT","ALL",criteria,null);
  var absenceDetails=service.ask(7,new AttendanceAnswerService.Request("那旷课明细呢",from,to,absence,"合成学期"),null);
  assertEquals("LESSONS",absenceDetails.query().grouping());assertEquals("ABSENCE_REPORT",absenceDetails.query().records());assertEquals(criteria,absenceDetails.query().absenceCriteria());
  assertEquals(result.facts().get("filters"),absenceDetails.facts().get("filters"));
  assertEquals(from.toString(),absenceDetails.facts().get("from"));assertEquals(to.toString(),absenceDetails.facts().get("to"));
  assertTrue(absenceDetails.facts().containsKey("absenceRecords"));
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void handoffFollowupsPreserveEveryBreakdownAndMultipleStudentNamesWithoutModel(){
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  f.set(f.lesson,f.own,"ABSENT");f.set(f.lesson,f.unregistered,"ABSENT");
  var from=LocalDate.of(2026,9,7);var to=LocalDate.of(2026,11,15);
  var phrases=Map.of("STUDENTS","那按学生列出考勤","CLASSES","那按班级列出结果",
      "TEACHERS","那按教师列出结果","COURSES","那按课程列出结果",
      "TREND","那每天的考勤","LESSONS","那按课次列出明细");
  for(var entry:phrases.entrySet())for(String suffix:List.of("","，旷课、迟到")){
   var previous=new AttendanceAnswerService.Query("SECRETARY","合成甲班","","合成用户2","合成合班课程",entry.getKey(),"ABSENT");
   var response=service.ask(7,new AttendanceAnswerService.Request(entry.getValue()+suffix,from,to,previous,"合成学期"),null);
   var query=response.query();
   assertEquals(entry.getKey(),query.grouping(),entry.getValue()+suffix);assertEquals("ATTENDANCE",query.records());
   assertEquals(List.of(previous.view(),previous.className(),previous.student(),previous.teacher(),previous.course(),previous.metric()),
       List.of(query.view(),query.className(),query.student(),query.teacher(),query.course(),query.metric()));
   assertEquals(from.toString(),response.facts().get("from"));assertEquals(to.toString(),response.facts().get("to"));
   assertEquals("合成学期",response.facts().get("semester"));assertEquals(3,count(response,"expected"));assertEquals(2,count(response,"absent"));
   assertFalse(response.facts().toString().contains("合成乙"),"No other-college student may cross the handoff boundary");
   if(entry.getKey().equals("STUDENTS")){
    @SuppressWarnings("unchecked") var rows=(List<Map<String,Object>>)response.facts().get("rows");
    var names=rows.stream().map(row->row.get("label")).toList();
    assertTrue(names.containsAll(List.of("合成甲","合成未注册")),names.toString());
    assertEquals(suffix.isEmpty()?2:3,rows.size());
    assertTrue(response.answer().contains("合成甲"));assertTrue(response.answer().contains("合成未注册"));
   }
  }
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void shortClassNameMatchesWholeNumberAndDoesNotBlendSimilarClasses(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  f.db.update("UPDATE teaching_classes SET name='合成2025级2班' WHERE id=?",f.classA);
  f.db.update("UPDATE teaching_classes SET name='合成2025级12班' WHERE id=?",f.classB);
  var query=new AttendanceAnswerService.Request("二班有几个人旷课？",request().from(),request().to(),null);
  var reply=service.ask(1,query,null);
  assertEquals("合成2025级2班",reply.query().className());
  assertEquals(1,count(reply,"absent"));
  verify(model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void studentWarningAndThresholdFollowupsUsePersistedSemesterFacts(){
  // Exercise the bounded local fallback only when the semantic planner is unavailable.
  doThrow(new IllegalStateException("synthetic provider offline")).when(model).chatStructured(anyList(),any());
  var warning=service.ask(4,new AttendanceAnswerService.Request("我的旷课提醒到哪一档了？",null,null,null),null);
  assertEquals("ABSENCE_WARNINGS",warning.facts().get("type"));
  assertTrue(warning.answer().contains("下一档 10 课时"));
  var next=service.ask(4,new AttendanceAnswerService.Request("那下一档呢？",null,null,warning.query(),"合成学期"),null);
  assertEquals(warning.facts(),next.facts());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(2,
      new AttendanceAnswerService.Request("我的旷课提醒？",null,null,null,"RECENT"),null)).getStatusCode().value());
  var first=service.ask(7,new AttendanceAnswerService.Request("本学期谁旷课至少2课时？",null,null,null,"CURRENT"),null);
  assertEquals(2,first.query().absenceCriteria().minimumHours());
  var follow=service.ask(7,new AttendanceAnswerService.Request("那看前1名",null,null,first.query(),"合成学期"),null);
  assertEquals(first.query().absenceCriteria(),follow.query().absenceCriteria());
  assertEquals("ABSENCE_REPORT",follow.facts().get("type"));
  var oldCourse=new TeachingService.CourseInput(UUID.randomUUID().toString(),f.classA,2L,"合成上学期课程","合成上学期",
      LocalDate.of(2026,5,4),1,"08:30","10:05",List.of(1),"合成教室");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(oldCourse,"合成甲班",List.of(f.own)));
  f.db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?",f.future,f.own);
  f.now.set(Instant.parse("2026-11-06T04:00:00Z"));
  var current=service.ask(4,new AttendanceAnswerService.Request("我的旷课提醒？",null,null,null,"CURRENT"),null);
  assertEquals("合成学期",current.facts().get("semester"));
  var earlier=service.ask(4,new AttendanceAnswerService.Request("我上学期缺勤几次？",null,null,null,"PREVIOUS"),null);
  assertEquals("合成上学期",earlier.facts().get("semester"));
 }
 @Test void revocationAndDataChangesDuringGenerationInvalidateWholeReply(){
  during=()->f.db.update("DELETE FROM teaching_grants WHERE user_id=7");assertEquals(403,assertThrows(ResponseStatusException.class,()->ask(7)).getStatusCode().value());
  during=()->f.set(f.past,f.own,"ON_TIME");assertEquals(409,assertThrows(ResponseStatusException.class,()->ask(6)).getStatusCode().value());
 }
 @Test void unmarkedNeverBecomesAbsentInVerifiedConclusion(){
  var r=ask(6);
  assertEquals("facts",r.mode());
  assertTrue(r.answer().startsWith("缺勤 1 人次。"));
  assertTrue(r.answer().contains("未计为缺勤"));
  assertTrue(r.answer().contains("合成甲"));
  assertEquals(1,count(r,"absent"));
 }
 @Test void invalidQueriesAreRejectedBeforeReadingAndDateRangeIsNeverSilentlyTruncated(){
  assertEquals(400,assertThrows(ResponseStatusException.class,()->service.ask(7,new AttendanceAnswerService.Request("全部考勤",LocalDate.of(2025,9,1),LocalDate.of(2026,11,1),null),x->{})).getStatusCode().value());verifyNoInteractions(model);
  interpretation.put("sql","SELECT * FROM users");assertEquals(502,assertThrows(ResponseStatusException.class,()->ask(7)).getStatusCode().value());assertEquals(2,payloads.size());
 }
 @Test void assistantCanReadTypedPendingLeaveAndCurrentSemesterFromAuthorizedRecords(){
  var corrections=f.context.getBean(AttendanceCorrectionService.class);corrections.request(4,f.lesson,new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),0,"EXCUSED","合成病假","LEAVE","SICK"),LeaveEvidenceFixtures.files());
  interpretation.put("records","LEAVE_REQUESTS");interpretation.put("leaveType","SICK");interpretation.put("requestState","PENDING");
  var pending=ask(7);assertEquals("LEAVE_REQUESTS",pending.facts().get("type"));assertEquals(1,pending.facts().get("rowTotal"));assertFalse(payloads.get(0).contains("合成病假"));assertFalse(pending.facts().get("rows").toString().contains("合成病假"));
  interpretation.put("records","ATTENDANCE");interpretation.put("leaveType","ALL");interpretation.put("requestState","ALL");
  var term=service.ask(7,new AttendanceAnswerService.Request("我负责学院本学期的考勤",null,null,null,"CURRENT"),x->{});assertEquals("合成学期",term.facts().get("semester"));assertEquals("2026-11-03",term.facts().get("from"));assertEquals("2026-11-11",term.facts().get("to"));
 }

 @Test void reviewLookupRequiresActualCounselorScopeAndKeepsOperationIdsOutOfTheModel(){
  var corrections=f.context.getBean(AttendanceCorrectionService.class);String id=UUID.randomUUID().toString();corrections.request(4,f.lesson,new AttendanceCorrectionService.Request(id,0,"EXCUSED","合成病假","LEAVE","SICK"),LeaveEvidenceFixtures.files());
  interpretation.put("records","LEAVE_REQUESTS");interpretation.put("requestState","PENDING");interpretation.put("leaveType","SICK");
  var request=new AttendanceAnswerService.Request("批准合成甲的病假",LocalDate.of(2026,11,2),LocalDate.of(2026,11,12),null,"","REVIEW");
  var secretary=service.ask(7,request,x->{});assertEquals("SECRETARY",secretary.facts().get("view"));
  assertFalse(((java.util.List<java.util.Map<String,Object>>)secretary.facts().get("rows")).stream().anyMatch(row->Boolean.TRUE.equals(row.get("can_review"))),"secretary cannot approve a legacy short leave");
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ask(4,request,x->{})).getStatusCode().value());
  var found=service.ask(6,request,x->{});assertEquals("COUNSELOR",found.facts().get("view"));
  @SuppressWarnings("unchecked") var rows=(List<Map<String,Object>>)found.facts().get("rows");assertEquals(1,rows.size());assertEquals(id,rows.get(0).get("request_id"));assertEquals(true,rows.get(0).get("can_review"));
  assertFalse(payloads.get(0).contains(id));assertFalse(payloads.get(0).contains("lesson_revision"));
  var preview=corrections.reviewPreview(6,f.lesson,"COUNSELOR",id);assertTrue(preview.canReview());
  assertEquals("PENDING",corrections.receipt(4,f.lesson,"STUDENT",id).status(),"lookup is not an approval");
  corrections.review(6,f.lesson,id,new AttendanceCorrectionService.Review(preview.lessonRevision(),true,"同意请假","COUNSELOR"));
  assertFalse(corrections.reviewPreview(6,f.lesson,"COUNSELOR",id).canReview());
  assertEquals("APPROVED",corrections.receipt(4,f.lesson,"STUDENT",id).status());
 }

}
