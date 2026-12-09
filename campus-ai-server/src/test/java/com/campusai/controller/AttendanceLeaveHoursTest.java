package com.campusai.controller;

import com.campusai.teaching.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Isolated synthetic roles and the real counselor approval / attendance / query services. */
@Timeout(30)
class AttendanceLeaveHoursTest {
 AttendanceAnswerServiceTest fixture;TeachingAnalyticsHttpTest f;AttendanceAnswerService service;String course,lesson;
 @BeforeEach void setup()throws Exception{
  fixture=new AttendanceAnswerServiceTest();fixture.setup();f=fixture.f;service=fixture.service;
  // Numeric fallback regressions; AI-first plans are covered independently by the stream/planning suites.
  doThrow(new IllegalStateException("synthetic planner offline")).when(fixture.model).chatStructured(anyList(),any());
  f.db.update("UPDATE teaching_attendance SET status='ON_TIME' WHERE status='EXCUSED'");
  course=UUID.randomUUID().toString();
  var input=new TeachingService.CourseInput(course,f.classA,2L,"合成请假比例课程","合成学期",LocalDate.of(2026,9,7),3,"08:30","10:05",List.of(5,6,7,8,9),"合成教室");
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(input,"合成甲班",List.of(f.own)));
  lesson=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at DESC LIMIT 1",String.class,course);
 }
 @AfterEach void close()throws Exception{fixture.close();}
 String submit(String target,String type){
  var corrections=f.context.getBean(AttendanceCorrectionService.class);String id=UUID.randomUUID().toString();
  int revision=f.teaching.detail(4,"STUDENT",target).lesson().revision();
  corrections.request(4,target,new AttendanceCorrectionService.Request(id,revision,"EXCUSED","合成请假审批联动", "LEAVE",type),LeaveEvidenceFixtures.files());return id;
 }
 void approve(String target,String id){
  var corrections=f.context.getBean(AttendanceCorrectionService.class);var preview=corrections.reviewPreview(6,target,"COUNSELOR",id);
  corrections.review(6,target,id,new AttendanceCorrectionService.Review(preview.lessonRevision(),true,"合成审批通过","COUNSELOR"));
 }
 AttendanceAnswerService.Response ask(long actor,String question,AttendanceAnswerService.Query previous){return service.ask(actor,new AttendanceAnswerService.Request(question,null,null,previous),null);}
 AttendanceRegisterService.HoursReport report(AttendanceAnswerService.Response answer){assertEquals("LEAVE_HOURS_REPORT",answer.facts().get("type"));return (AttendanceRegisterService.HoursReport)answer.facts().get("report");}
 @ParameterizedTest @ValueSource(strings={"请假5分之一有没有","请假五分之一有没有","请假1/5有没有","请假20%有没有","请假百分之二十有没有"})
 void equivalentSpokenFractionsUseCurrentTermAndActualApprovedHours(String question){
  approve(lesson,submit(lesson,"SICK"));var answer=ask(7,question,null);var report=report(answer);
  assertEquals("合成学期",answer.facts().get("semester"));assertEquals("EXCUSED",answer.query().metric());assertEquals("LEAVE_HOURS_REPORT",answer.query().records());
  assertEquals(1,report.total());assertEquals(2,report.items().get(0).hours());assertEquals(10,report.items().get(0).courses().get(0).scheduledHours());
  assertEquals(1,report.criteria().courseNumerator());assertEquals(5,report.criteria().courseDenominator());assertTrue(report.criteria().inclusiveRatio());
  assertTrue(answer.answer().contains("2 / 10 课时（20%）"));assertFalse(answer.answer().contains("旷课"));assertFalse(answer.answer().contains("提交请假"));
  assertEquals("IMPORTED_SEMESTER_SCHEDULE",answer.facts().get("denominatorBasis"));assertEquals(false,answer.facts().get("denominatorComplete"));
  verify(fixture.model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void exactBoundariesAndNonUnitFractionsAreNotRounded(){
  approve(lesson,submit(lesson,"SICK"));
  assertEquals(0,report(ask(7,"请假超过20%的人",null)).total());
  assertEquals(1,report(ask(7,"请假达到12.5%的人",null)).total());
  assertEquals(1,report(ask(7,"请假超过12.5%的人",null)).total());
  assertEquals(0,report(ask(7,"请假达到25%的人",null)).total());
  var twoFifths=report(ask(7,"请假达到2/5的人",null));assertEquals(2,twoFifths.criteria().courseNumerator());assertEquals(5,twoFifths.criteria().courseDenominator());assertEquals(0,twoFifths.total());
  for(String invalid:List.of("0/0","1/0","0%","101%","5分之0"))assertEquals(400,assertThrows(ResponseStatusException.class,()->ask(7,"请假"+invalid+"有没有",null)).getStatusCode().value());
 }
 @Test void pendingApprovedFutureAndFourRolesStayDistinct(){
  String id=submit(lesson,"SICK");assertEquals(0,report(ask(7,"请假5分之一有没有",null)).total());approve(lesson,id);
  for(long actor:List.of(4L,2L,6L,7L)){
   var r=report(ask(actor,"请假5分之一有没有",null));assertEquals(1,r.total());assertEquals(f.own,r.items().get(0).studentId());
  }
  for(long actor:List.of(5L,3L))assertEquals(0,report(ask(actor,"请假5分之一有没有",null)).total());
  assertEquals(404,assertThrows(ResponseStatusException.class,()->ask(9,"请假5分之一有没有",null)).getStatusCode().value());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->ask(4,"全院请假达到1/5的人",null)).getStatusCode().value());
  String future=submit(f.future,"PERSONAL");approve(f.future,future);
  assertEquals(0,report(ask(7,"《合成合班课程》请假达到1/5的人",null)).total());
  assertEquals(1,report(ask(7,"病假达到1/5的人",null)).total());assertEquals(0,report(ask(7,"事假达到1/5的人",null)).total());
  verify(fixture.model,atLeastOnce()).chatStructured(anyList(),any());
 }
 @Test void followupChangesMetricWithoutReusingAbsenceAndKeepsDetailsAndSubjects(){
  approve(lesson,submit(lesson,"SICK"));
  var absent=ask(7,"《合成请假比例课程》旷课达到1/5的人",null);
  var answer=ask(7,"那请假达到1/5呢",absent.query());assertEquals(1,report(answer).total());assertEquals("合成请假比例课程",answer.query().course());assertEquals("EXCUSED",answer.query().metric());
  var own=ask(4,"我的病假达到1/5了吗",null);var detail=ask(4,"那请假明细呢",own.query());
  assertEquals("SICK",detail.query().leaveType());assertEquals(own.query().absenceCriteria(),detail.query().absenceCriteria());
  assertEquals("LESSONS",detail.query().grouping());var rows=(AttendanceRegisterService.HourRecords)detail.facts().get("hourRecords");assertEquals(1,rows.total());assertEquals(2,rows.items().get(0).hours());
  var switched=ask(4,"那旷课呢",own.query());assertEquals("ABSENCE_REPORT",switched.facts().get("type"));assertEquals("ABSENT",switched.query().metric());assertEquals(own.query().absenceCriteria(),switched.query().absenceCriteria());
 }
 @Test void plainLeaveHoursNeverAppendAbsenceHoursAndDatesOnlyLimitTheNumerator(){
  approve(lesson,submit(lesson,"SICK"));var answer=ask(4,"我的请假考勤多少课时",null);
  assertEquals(2,report(answer).items().get(0).hours());assertFalse(answer.facts().containsKey("absenceHours"));assertFalse(answer.answer().contains("缺勤"));
  var date=LocalDate.of(2026,11,4);var dated=service.ask(7,new AttendanceAnswerService.Request("今天请假达到五分之一的人",date,date,null),null);
  assertEquals(date.toString(),dated.facts().get("from"));assertEquals(10,report(dated).items().get(0).courses().get(0).scheduledHours());
  var earlier=date.minusDays(7);var prior=service.ask(7,new AttendanceAnswerService.Request("那上周呢",earlier,earlier,dated.query()),null);
  assertEquals(earlier.toString(),prior.facts().get("from"));assertEquals(0,report(prior).total());
 }
 @Test void incompleteSchedulesAreNotReportedAsZeroPercent(){
  approve(lesson,submit(lesson,"SICK"));
  f.db.update("UPDATE teaching_lessons SET ends_at=DATEADD('MINUTE',20,starts_at) WHERE course_id=? AND id<>?",course,lesson);
  var answer=ask(4,"我的请假五分之一有没有",null);assertEquals(0,report(answer).total());assertTrue(report(answer).unknownSchedules()>0);
  assertTrue(answer.answer().contains("暂不能完整判断"));assertTrue(answer.answer().contains("待核对"));assertFalse(answer.answer().contains("0%"));
 }
 @Test void manuallyMarkedExcusedWithoutCounselorApprovalDoesNotBecomeApprovedHours(){
  f.set(lesson,f.own,"EXCUSED");assertEquals(0,report(ask(7,"请假5分之一有没有",null)).total());
 }
}
