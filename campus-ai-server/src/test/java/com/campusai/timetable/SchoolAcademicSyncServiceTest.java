package com.campusai.timetable;
import com.campusai.mapper.UserMapper;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class SchoolAcademicSyncServiceTest {
 final ObjectMapper json=new ObjectMapper();final SchoolAcademicClient client=mock(SchoolAcademicClient.class);final CourseScheduleService schedules=mock(CourseScheduleService.class);final UserMapper users=mock(UserMapper.class);final SchoolAcademicAttendanceBridge attendance=mock(SchoolAcademicAttendanceBridge.class);
 SchoolAcademicSyncService fixture(){User user=new User();user.setId(101L);user.setSchoolId(1L);user.setStatus(1);when(users.findById(101L)).thenReturn(user);when(schedules.get(101L)).thenReturn(new CourseScheduleService.State(null));when(client.login("student","synthetic-password")).thenReturn(json.readTree("{\"token\":\"synthetic-token\",\"secret\":\"synthetic-secret\",\"user_info\":{\"user_code\":\"student\",\"user_name\":\"合成学生\",\"biz_type_infos\":[{\"id\":1}]}}"));when(client.call(eq("/common/get-semester"),anyMap(),anyString(),anyString())).thenReturn(json.readTree("[{\"id\":1,\"name\":\"合成跨年学期\",\"current\":true,\"start_date\":\"2026-12-21\",\"end_date\":\"2027-01-10\"}]"));when(client.call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString())).thenAnswer(call->{Map<String,String> p=call.getArgument(1);return json.readTree("[{\"course_name\":\"合成晚课\",\"date\":\""+p.get("start_date")+"\",\"start_time\":\"18:20\",\"end_time\":\"21:25\",\"room\":\"F1-110\"}]");});when(client.call(eq("/student/user/detail"),anyMap(),anyString(),anyString())).thenReturn(json.readTree("[]"));when(schedules.saveAcademicImported(eq(101L),any(),eq(1L),any())).thenAnswer(call->{CourseScheduleService.Input i=call.getArgument(1);return new CourseScheduleService.State(new CourseScheduleService.Snapshot(1,i.semester(),i.firstMonday(),i.remindDays(),i.courses(),Instant.now(),Instant.now()));});when(attendance.commit(eq(101L),any(),any(),eq(1L),any())).thenAnswer(call->new SchoolAcademicAttendanceBridge.Committed(schedules.saveAcademicImported(101L,call.getArgument(1),1L,call.getArgument(4)),null));when(attendance.reconcile(eq(101L),any(),any(),eq(1L),any(),any(),any())).thenReturn(new SchoolAcademicAttendanceBridge.Link("UNLINKED",null));return new SchoolAcademicSyncService(client,schedules,users,attendance,1);}
 @Test void readsEveryWeekBeforeSingleCommitIncludingCrossYearAndEvenings(){var r=fixture().sync(101,"student","synthetic-password",0,()->true);assertEquals(3,r.weeks());assertEquals(3,r.occurrences());assertEquals(List.of(1,2,3),r.schedule().courses().get(0).weeks());assertEquals("21:25",r.schedule().courses().get(0).endTime());assertEquals("合成学生",r.profile().name());verify(schedules,times(1)).saveAcademicImported(eq(101L),any(),eq(1L),any());verify(client,times(3)).call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString());}
 @Test void separateIdentityVerificationUsesOnlyTheAuthenticatedProfileAndRechecksSession(){
  var service=fixture();
  when(client.call(eq("/student/user/detail"),anyMap(),anyString(),anyString())).thenReturn(json.readTree("""
    [{"content":[{"title":"学号","content":"S001"},{"title":"姓名","content":"合成学生"},
    {"title":"学院","content":"合成学院"},{"title":"行政班","content":"合成班"}]}]
    """));
  service.verifyIdentity(101,"student","synthetic-password",()->true);
  verify(attendance).verifyIdentity(eq(101L),eq(1L),eq(new SchoolAcademicSyncService.Profile("合成学生","S001","合成学院","合成班")),any());
  verify(client,never()).call(eq("/common/get-semester"),anyMap(),anyString(),anyString());
  verifyNoInteractions(schedules);
  assertEquals(401,assertThrows(ResponseStatusException.class,()->service.verifyIdentity(101,"student","synthetic-password",()->false)).getStatusCode().value());
 }
 @Test void failedMiddleWeekNeverWritesPartialData(){var service=fixture();when(client.call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString())).thenAnswer(call->{Map<String,String> p=call.getArgument(1);if(p.get("start_date").equals("2026-12-28"))throw SchoolAcademicClient.unavailable();return json.readTree("[]");});assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",0,()->true));verify(schedules,never()).saveAcademicImported(any(),any(),anyLong(),any());}
 @Test void schoolVerifiedNumberAndNameCanBeMatchedWhenOptionalProfileEndpointIsUnavailable(){
  var service=fixture();
  when(client.call(eq("/student/user/detail"),anyMap(),anyString(),anyString())).thenThrow(SchoolAcademicClient.unavailable());
  service.verifyIdentity(101,"student","synthetic-password",()->true);
  verify(attendance).verifyIdentity(eq(101L),eq(1L),eq(new SchoolAcademicSyncService.Profile("合成学生","student","","")),any());
  verifyNoInteractions(schedules);
 }
 @Test void submittedUsernameIsNotAReplacementForAMissingSchoolStudentNumber(){
  var service=fixture();
  when(client.login("student","synthetic-password")).thenReturn(json.readTree("""
    {"token":"synthetic-token","secret":"synthetic-secret","user_info":{"user_name":"合成学生","biz_type_infos":[{"id":1}]}}
    """));
  assertEquals(422,assertThrows(ResponseStatusException.class,()->service.verifyIdentity(101,"student","synthetic-password",()->true)).getStatusCode().value());
  verifyNoInteractions(attendance,schedules);
 }
 @Test void allProgramsUseTheirOwnTermAndShareTheRealCalendarWeek() {
  var service=fixture();
  multiProgramLogin();
  when(client.call(eq("/common/get-semester"),anyMap(),anyString(),anyString())).thenAnswer(call->{
   Map<String,String> fields=call.getArgument(1);
   return "micro".equals(fields.get("biz_type_id"))
      ? json.readTree("[{\"id\":2,\"current\":true,\"start_date\":\"2026-12-28\",\"end_date\":\"2027-01-03\"}]")
      : json.readTree("[{\"id\":1,\"current\":true,\"start_date\":\"2026-12-21\",\"end_date\":\"2027-01-10\"}]");
  });
  when(client.call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString())).thenAnswer(call->{
   Map<String,String> fields=call.getArgument(1);
   boolean micro="micro".equals(fields.get("biz_type_id"));
   assertEquals(micro?"2":"1",fields.get("semester_id"));
   String day=fields.get("start_date");
   assertFalse(micro && !day.equals("2026-12-28"));
   var rows=json.createArrayNode();
   rows.addObject().put("course_name","合成共修课").put("date",day).put("start_time","08:30").put("end_time","10:05").put("room","D-100");
   rows.addObject().put("course_name",micro?"合成微专业":"合成主专业").put("date",day).put("start_time","10:20").put("end_time","11:55").put("room","D-200");
   return rows;
  });
  var saved=service.sync(101,"student","synthetic-password",0,()->true);
  assertEquals(3,saved.weeks());
  assertEquals(7,saved.occurrences());
  assertEquals(LocalDate.of(2026,12,21),saved.schedule().firstMonday());
  assertEquals(List.of(2),saved.schedule().courses().stream().filter(course->course.name().equals("合成微专业")).findFirst().orElseThrow().weeks());
  assertEquals(List.of(1,2,3),saved.schedule().courses().stream().filter(course->course.name().equals("合成共修课")).findFirst().orElseThrow().weeks());
  verify(client,times(4)).call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString());
 }
 @Test void failedProgramReadKeepsThePreviousPersonalSchedule() {
  var service=fixture();
  multiProgramLogin();
  when(client.call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString())).thenAnswer(call->{
   Map<String,String> fields=call.getArgument(1);
   if ("micro".equals(fields.get("biz_type_id"))) throw SchoolAcademicClient.unavailable();
   return json.readTree("[]");
  });
  assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",0,()->true));
  verifyNoInteractions(attendance);
  verify(schedules,never()).saveAcademicImported(any(),any(),anyLong(),any());
 }
 private void multiProgramLogin() {
  when(client.login("student","synthetic-password")).thenReturn(json.readTree("""
    {"token":"synthetic-token","secret":"synthetic-secret","user_info":{"user_code":"S001","user_name":"合成学生",
    "biz_type_infos":[{"id":"micro"},{"id":"primary"},{"id":"micro"}]}}
    """));
 }
 @Test void revokedSessionStopsFurtherReadsAndCommit(){var service=fixture();var active=new AtomicBoolean(true);when(client.call(eq("/common/get-semester"),anyMap(),anyString(),anyString())).thenAnswer(call->{active.set(false);return json.readTree("[{\"id\":1,\"current\":true,\"start_date\":\"2026-12-21\",\"end_date\":\"2027-01-10\"}]");});assertEquals(401,assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",0,active::get)).getStatusCode().value());verify(client,never()).call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString());verify(schedules,never()).saveAcademicImported(any(),any(),anyLong(),any());}
 @Test void wrongSchoolRevisionOrEmptySemesterNeverOverwrite(){var service=fixture();assertEquals(409,assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",1,()->true)).getStatusCode().value());verify(client,never()).login(anyString(),anyString());when(client.call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString())).thenReturn(json.readTree("[]"));assertEquals(422,assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",0,()->true)).getStatusCode().value());users.findById(101L).setSchoolId(2L);assertEquals(403,assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",0,()->true)).getStatusCode().value());verify(schedules,never()).saveAcademicImported(any(),any(),anyLong(),any());}
 @Test void optionalProfileFailureKeepsCompleteCourses(){var service=fixture();when(client.call(eq("/student/user/detail"),anyMap(),anyString(),anyString())).thenThrow(SchoolAcademicClient.unavailable());assertEquals(1,service.sync(101,"student","synthetic-password",0,()->true).warnings().size());}
 @Test void identityMismatchBeforeCommitNeverWritesThePersonalSchedule(){var service=fixture();when(attendance.commit(eq(101L),any(),any(),eq(1L),any())).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"合成学籍冲突"));assertEquals(409,assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",0,()->true)).getStatusCode().value());verify(schedules,never()).saveAcademicImported(any(),any(),anyLong(),any());}
 @Test void anUnmatchedRosterKeepsItsSpecificIssueWithTheSuccessfulImport() {
  var service = fixture();
  var issue = SchoolAcademicAttendanceBridge.LinkIssue.ACTIVE_ROSTER_MISSING;
  when(attendance.commit(eq(101L), any(), any(), eq(1L), any())).thenAnswer(call -> {
   var saved = schedules.saveAcademicImported(101L, call.getArgument(1), 1L, call.getArgument(4));
   return new SchoolAcademicAttendanceBridge.Committed(saved, issue);
  });
  var result = service.sync(101, "student", "synthetic-password", 0, () -> true);
  assertEquals(1, result.schedule().revision());
  assertEquals("UNLINKED", result.attendance().state());
  assertEquals(issue, result.attendance().issue());
 }
 @Test void optionalAttendanceReadFailureCannotTurnASuccessfulCommitIntoAnUnknownWrite(){var service=fixture();when(attendance.reconcile(eq(101L),any(),any(),eq(1L),any(),any(),any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic unavailable"));var result=service.sync(101,"student","synthetic-password",0,()->true);assertEquals(1,result.schedule().revision());assertEquals("UNAVAILABLE",result.attendance().state());verify(schedules,times(1)).saveAcademicImported(eq(101L),any(),eq(1L),any());}
 @Test void revokedSessionDuringAttendanceComparisonCannotReturnPrivateReceipt(){var service=fixture();var active=new AtomicBoolean(true);when(attendance.reconcile(eq(101L),any(),any(),eq(1L),any(),any(),any())).thenAnswer(call->{active.set(false);return new SchoolAcademicAttendanceBridge.Link("UNLINKED",null);});assertEquals(401,assertThrows(ResponseStatusException.class,()->service.sync(101,"student","synthetic-password",0,active::get)).getStatusCode().value());verify(schedules,times(1)).saveAcademicImported(eq(101L),any(),eq(1L),any());}
 @Test void resyncReadsFreshWeeklyDataAndReplacesOnlyTheUpdatedOccurrences(){
  var service=fixture();var first=LocalDate.of(2026,12,21);var old=new CourseScheduleService.Snapshot(4,"合成跨年学期",first,7,List.of(new CourseScheduleService.Course("合成晚课",1,"18:20","21:25",List.of(1,2,3),"F1-110")),Instant.now(),Instant.now());when(schedules.get(101L)).thenReturn(new CourseScheduleService.State(old));
  when(client.call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString())).thenAnswer(call->{Map<String,String> p=call.getArgument(1);String day=p.get("start_date");return json.readTree("[{\"course_name\":\"合成晚课\",\"date\":\""+day+"\",\"start_time\":\"18:20\",\"end_time\":\"21:25\",\"room\":\""+(day.equals("2026-12-28")?"F1-111":"F1-110")+"\"}]");});
  when(schedules.saveAcademicImported(eq(101L),any(),eq(1L),any())).thenAnswer(call->{CourseScheduleService.Input i=call.getArgument(1);assertEquals(4,i.revision());return new CourseScheduleService.State(new CourseScheduleService.Snapshot(5,i.semester(),i.firstMonday(),i.remindDays(),i.courses(),Instant.now(),Instant.now()));});
  var result=service.sync(101,"student","synthetic-password",4,()->true);assertEquals(5,result.schedule().revision());assertEquals(3,result.occurrences());assertEquals(2,result.schedule().courses().size());assertEquals(List.of(2),result.schedule().courses().stream().filter(c->c.room().equals("F1-111")).findFirst().orElseThrow().weeks());assertEquals(List.of(1,3),result.schedule().courses().stream().filter(c->c.room().equals("F1-110")).findFirst().orElseThrow().weeks());verify(schedules,times(1)).saveAcademicImported(eq(101L),any(),eq(1L),any());
 }
}
