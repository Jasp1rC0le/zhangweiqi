package com.campusai.controller;
import com.campusai.teaching.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.usermodel.CellType;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;import java.util.*;import java.io.*;import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
@Timeout(30) class AttendanceRegisterWorkflowTest {
 TeachingAnalyticsHttpTest f;AttendanceRegisterService service;AttendanceCorrectionService corrections;
 @BeforeEach void setup()throws Exception{f=new TeachingAnalyticsHttpTest();f.setup();f.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN leave_type VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED'");f.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN parent_leave_id VARCHAR(36)");service=new AttendanceRegisterService(f.db,f.teaching,f.clock);corrections=f.context.getBean(AttendanceCorrectionService.class);}
 @AfterEach void close()throws Exception{f.close();}
 AttendanceRegisterService.Filter filter(String view){return new AttendanceRegisterService.Filter(view,LocalDate.of(2026,11,2),LocalDate.of(2026,11,8),"","","",List.of(),"ALL","ALL","",false);}
 AttendanceRegisterService.Filter selected(String view,List<String> lessons,String status,String type){return new AttendanceRegisterService.Filter(view,LocalDate.of(2026,11,2),LocalDate.of(2026,11,12),"","","",lessons,status,type,"",false);}
 @Test void rolesKeepHistoricalScopeAndFilterBeforePaging(){
  assertEquals(5,service.snapshot(7,filter("SECRETARY")).rows().size());assertEquals(6,service.snapshot(2,filter("TEACHER")).rows().size());assertEquals(2,service.snapshot(4,filter("STUDENT")).rows().size());
  var data=service.snapshot(7,selected("SECRETARY",List.of(),"ABSENT","ALL"));assertEquals(1,data.rows().size());assertEquals(f.own,data.rows().get(0).studentId());
  var unknown=service.snapshot(6,selected("COUNSELOR",List.of(),"UNKNOWN","ALL"));assertEquals(1,unknown.summary().get("unmarked"));assertEquals(0,unknown.summary().get("absent"));
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.snapshot(4,filter("SECRETARY"))).getStatusCode().value());assertEquals(0,service.snapshot(9,filter("ADMIN")).rows().size());
 }
 @Test void selectedLessonsAreAllAuthorizedOrNothingIsReturned(){
  assertEquals(3,service.snapshot(7,selected("SECRETARY",List.of(f.lesson),"ALL","ALL")).rows().size());var otherLesson=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id<>? AND class_id=?",String.class,f.course,f.classB);
  assertEquals(404,assertThrows(ResponseStatusException.class,()->service.snapshot(7,selected("SECRETARY",List.of(f.lesson,otherLesson),"ALL","ALL"))).getStatusCode().value());assertEquals(400,assertThrows(ResponseStatusException.class,()->service.snapshot(7,selected("SECRETARY",List.of(f.lesson,f.lesson),"ALL","ALL"))).getStatusCode().value());
 }
 @Test void semesterExceeds31DaysAndWorkbookHasDatesSymbolsAndLiteralNames()throws Exception{
  String course=UUID.randomUUID().toString();f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classA,2L,"学期测试课程","2026-2027学年第1学期",LocalDate.of(2026,9,7),1,"08:30","10:05",List.of(1,5,10,20),"合成教室"),"合成甲班",List.of(f.own,f.unregistered)));
  assertTrue(service.catalog(2,"TEACHER").courses().stream().anyMatch(c->c.id().equals(course)));
  var input=new AttendanceRegisterService.Filter("TEACHER",null,null,"2026-2027学年第1学期","",course,List.of(),"ALL","ALL","",true);var data=service.snapshot(2,input);assertEquals(8,data.rows().size());assertTrue(data.filter().to().isAfter(data.filter().from().plusDays(31)));
  f.db.update("UPDATE teaching_attendance SET student_name='=SUM(1,2)' WHERE student_id=? AND lesson_id IN (SELECT id FROM teaching_lessons WHERE course_id=?)",f.own,course);data=service.snapshot(2,input);
  byte[] bytes=new AttendanceRegisterWriter().write(data);
  try(var book=new XSSFWorkbook(new ByteArrayInputStream(bytes))){
   assertEquals(2,book.getNumberOfSheets());
   var sheet=book.getSheetAt(0);
   assertEquals(1,sheet.getRow(5).getCell(5).getNumericCellValue());
   assertEquals(20,sheet.getRow(5).getCell(24).getNumericCellValue());
   assertEquals("修读方式",sheet.getRow(5).getCell(25).getStringCellValue());
   assertEquals(CellType.NUMERIC,sheet.getRow(6).getCell(5).getCellType());
   assertEquals("m/d",sheet.getRow(6).getCell(5).getCellStyle().getDataFormatString());
   assertEquals("hh:mm",sheet.getRow(7).getCell(5).getCellStyle().getDataFormatString());
   assertEquals(CellType.BLANK,sheet.getRow(6).getCell(6).getCellType());
   assertEquals(CellType.STRING,sheet.getRow(8).getCell(2).getCellType());
   assertEquals("=SUM(1,2)",sheet.getRow(8).getCell(2).getStringCellValue());
   assertEquals("—",sheet.getRow(8).getCell(25).getStringCellValue());
   assertEquals(5,sheet.getPaneInformation().getVerticalSplitPosition());
   assertEquals(8,sheet.getPaneInformation().getHorizontalSplitPosition());
   assertEquals(11,book.getSheet("记录明细").getLastRowNum());
   assertEquals("合成甲班",book.getSheet("记录明细").getRow(4).getCell(7).getStringCellValue());
  }
  Files.createDirectories(Path.of("../.local"));Files.write(Path.of("../.local/attendance-register-synthetic.xlsx"),bytes);
 }
 @Test void sickLeaveTravelsStudentCounselorTeacherAndLeader(){
  String id=UUID.randomUUID().toString();var item=corrections.request(4,f.lesson,new AttendanceCorrectionService.Request(id,0,"EXCUSED","合成病假事由","LEAVE","SICK"),LeaveEvidenceFixtures.files());assertEquals("SICK",item.leaveType());assertEquals("ON_TIME",f.teaching.detail(4,"STUDENT",f.lesson).entries().get(0).status());
  assertEquals(1,corrections.inbox(6,"COUNSELOR","PENDING",0,20,"SICK").total());assertEquals(0,corrections.inbox(6,"COUNSELOR","PENDING",0,20,"PERSONAL").total());assertEquals(1,service.leaveRequests(7,selected("SECRETARY",List.of(),"ALL","SICK"),"PENDING").get("rowTotal"));
  assertEquals(403,assertThrows(ResponseStatusException.class,()->corrections.review(2,f.lesson,id,new AttendanceCorrectionService.Review(0,true,"合成审核","TEACHER"))).getStatusCode().value());
  var approved=corrections.review(6,f.lesson,id,new AttendanceCorrectionService.Review(0,true,"合成导员批准","COUNSELOR"));assertEquals("APPROVED",approved.status());assertEquals("SICK",approved.leaveType());
  var teacher=f.teaching.detail(2,"TEACHER",f.lesson);assertTrue(teacher.entries().stream().filter(r->r.studentId().equals(f.own)).findFirst().orElseThrow().leaveApproved());assertEquals("ABSENT",teacher.entries().stream().filter(r->r.studentId().equals(f.other)).findFirst().orElseThrow().status());assertEquals(1,service.snapshot(7,selected("SECRETARY",List.of(),"EXCUSED","SICK")).rows().size());
  assertEquals(409,assertThrows(ResponseStatusException.class,()->f.teaching.mark(2,f.lesson,new TeachingService.RollCall(teacher.lesson().revision(),List.of(new TeachingService.Mark(f.own,"ABSENT")),"不能覆盖获批请假",false))).getStatusCode().value());
 }
 @Test void typedReplayCannotChangeLeaveTypeAndLegacyIsNotGuessed(){
  String id=UUID.randomUUID().toString();corrections.request(4,f.lesson,new AttendanceCorrectionService.Request(id,0,"EXCUSED","同一原因","LEAVE","PERSONAL"),LeaveEvidenceFixtures.files());assertEquals(409,assertThrows(ResponseStatusException.class,()->corrections.request(4,f.lesson,new AttendanceCorrectionService.Request(id,0,"EXCUSED","同一原因","LEAVE","OFFICIAL"),LeaveEvidenceFixtures.files())).getStatusCode().value());
  assertEquals(1,corrections.inbox(6,"COUNSELOR","PENDING",0,20,"PERSONAL").total());assertEquals(0,service.snapshot(7,selected("SECRETARY",List.of(),"EXCUSED","SICK")).rows().size());assertEquals(1,service.snapshot(7,selected("SECRETARY",List.of(),"EXCUSED","UNSPECIFIED")).rows().size());
 }
 @Test void saveProgressNeverMarksUnknownAndIncompleteFinishFails(){
  var detail=f.teaching.detail(2,"TEACHER",f.lesson);var after=f.teaching.mark(2,f.lesson,new TeachingService.RollCall(detail.lesson().revision(),List.of(),"保存当前进度",false));assertEquals(detail.lesson().counts(),after.lesson().counts());assertFalse(after.lesson().finalized());assertEquals(400,assertThrows(ResponseStatusException.class,()->f.teaching.mark(2,f.lesson,new TeachingService.RollCall(after.lesson().revision(),List.of(),"保存本次点名",true))).getStatusCode().value());
 }
 @Test void fourPeriodsAndPartialCorrectionsRecalculateTheStudentWarningAndTeacherRegister()throws Exception {
  f.db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods SMALLINT");
  f.db.update("UPDATE teaching_lessons SET ends_at=? WHERE id=?",java.sql.Timestamp.from(Instant.parse("2026-11-04T03:55:00Z")),f.lesson);
  var original=f.teaching.detail(2,"TEACHER",f.lesson);
  assertEquals(4,original.plannedPeriods());
  assertEquals(f.classA,original.entries().stream().filter(row->row.studentId().equals(f.transferred)).findFirst().orElseThrow().classId());
  assertEquals(f.classB,original.entries().stream().filter(row->row.studentId().equals(f.other)).findFirst().orElseThrow().classId());
  var marked=f.teaching.mark(2,f.lesson,new TeachingService.RollCall(0,List.of(new TeachingService.Mark(f.own,"ABSENT",2)),"合成漏后两节",false));
  assertEquals(2,f.teaching.detail(4,"STUDENT",f.lesson).entries().get(0).absencePeriods());
  var warnings=service.absenceWarnings(4,"合成学期");
  assertEquals(4,warnings.missedHours());
  var course=warnings.courses().stream().filter(row->row.courseId().equals(f.course)).findFirst().orElseThrow();
  assertEquals(6,course.scheduledHours());
  assertEquals(4,course.exceededDenominator()); // Exactly 1/3 exceeds 1/4 only.
  var filter=new AttendanceRegisterService.Filter("TEACHER",null,null,"合成学期",f.classA,"",List.of(f.lesson),"ABSENT","ALL","",false);
  var records=service.snapshot(2,filter);
  assertEquals(1,records.rows().size());
  assertEquals(2,records.rows().get(0).absenceHours());
  try(var book=new XSSFWorkbook(new ByteArrayInputStream(new AttendanceRegisterWriter().write(records)))){
   assertEquals(2,book.getSheet("记录明细").getRow(4).getCell(13).getNumericCellValue());
  }
  assertTrue(service.snapshot(3,selected("TEACHER",List.of(),"ABSENT","ALL")).rows().isEmpty());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.absenceWarnings(2,"合成学期")).getStatusCode().value());
  assertThrows(ResponseStatusException.class,()->f.teaching.mark(2,f.lesson,new TeachingService.RollCall(marked.lesson().revision(),List.of(new TeachingService.Mark(f.own,"ABSENT",4)),"无效部分课时",false)));
  var full=f.teaching.mark(2,f.lesson,new TeachingService.RollCall(marked.lesson().revision(),List.of(new TeachingService.Mark(f.own,"ABSENT")),"合成全程未到",false));
  assertEquals(marked.lesson().revision()+1,full.lesson().revision());
  assertEquals(6,service.absenceWarnings(4,"合成学期").missedHours());
  assertEquals(3,service.absenceWarnings(4,"合成学期").courses().stream().filter(row->row.courseId().equals(f.course)).findFirst().orElseThrow().exceededDenominator());
  f.teaching.mark(2,f.lesson,new TeachingService.RollCall(full.lesson().revision(),List.of(new TeachingService.Mark(f.own,"LATE")),"合成记录更正",false));
  assertEquals(2,service.absenceWarnings(4,"合成学期").missedHours());
 }
 @Test void personalWarningFollowupKeepsTheVerifiedSemesterWithoutCallingThePlanner() {
  String oldTerm="合成历史学期", oldCourse=UUID.randomUUID().toString();
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(
      new TeachingService.CourseInput(oldCourse,f.classA,2L,"合成历史课程",oldTerm,
          LocalDate.of(2026,10,12),1,"08:30","11:55",List.of(1),"合成教室"),"合成班",List.of(f.own)));
  f.db.update("UPDATE teaching_attendance SET status='ABSENT' WHERE student_id=? AND lesson_id IN (SELECT id FROM teaching_lessons WHERE course_id=?)",
      f.own,oldCourse);
  var users=org.mockito.Mockito.mock(com.campusai.mapper.UserMapper.class);
  var student=new com.campusai.user.entity.User();
  student.setId(4L);student.setSchoolId(1L);student.setStatus(1);student.setRole("STUDENT");
  org.mockito.Mockito.when(users.findById(4L)).thenReturn(student);
  var model=org.mockito.Mockito.mock(com.campusai.ai.client.AiModelClient.class);
  var answers=new AttendanceAnswerService(f.teaching,f.context.getBean(TeachingAnalyticsService.class),users,model,id->{},
      org.mockito.Mockito.mock(com.campusai.ai.usage.AiUsageRecorder.class),f.json,service);
  var first=answers.ask(4,new AttendanceAnswerService.Request("我想查我的旷课提醒",null,null,null,oldTerm),null);
  var period=new AttendanceAnswerService.Period(LocalDate.parse(first.facts().get("from").toString()),
      LocalDate.parse(first.facts().get("to").toString()),oldTerm);
  for(String question:List.of("下一档提醒","下一档还差几课时","还有多少课时","哪几门课超标")){
   var next=answers.ask(4,new AttendanceAnswerService.Request(question,null,null,first.query(),null,
       "READ",null,period,"ATTENDANCE"),null);
   assertEquals(oldTerm,next.facts().get("semester"),question);
   assertEquals(service.absenceWarnings(4,oldTerm),next.facts().get("warning"),question);
   assertTrue(next.answer().contains("下一档 10 课时，还差 6 课时"),next.answer());
  }
  org.mockito.Mockito.verifyNoInteractions(model);
 }
 @Test void mixedRolesReadTheirOwnWarningsBeforePlanning(){
  f.db.update("UPDATE users SET role='ADMIN' WHERE id=4");
  var users=org.mockito.Mockito.mock(com.campusai.mapper.UserMapper.class);
  var admin=new com.campusai.user.entity.User();
  admin.setId(4L);admin.setSchoolId(1L);admin.setStatus(1);admin.setRole("ADMIN");
  org.mockito.Mockito.when(users.findById(4L)).thenReturn(admin);
  var model=org.mockito.Mockito.mock(com.campusai.ai.client.AiModelClient.class);
  org.mockito.Mockito.doThrow(new IllegalStateException("合成测试中模型未配置"))
      .when(model).chatStructured(org.mockito.ArgumentMatchers.anyList(),org.mockito.ArgumentMatchers.any());
  var answers=new AttendanceAnswerService(f.teaching,f.context.getBean(TeachingAnalyticsService.class),users,model,id->{},
      org.mockito.Mockito.mock(com.campusai.ai.usage.AiUsageRecorder.class),f.json,service);
  String term="合成学期";
  var expected=service.absenceWarnings(4,term);
  assertEquals(2,expected.missedHours());
  for(String question:List.of("帮我查一下本人的缺课预警","本人有旷课提醒吗","我这个学期有没有旷课提醒")){
   var answer=answers.ask(4,new AttendanceAnswerService.Request(question,null,null,null,term),null);
   assertEquals("facts",answer.mode(),question+" "+answer.answer());
   assertEquals("STUDENT",answer.query().view(),question);
   assertEquals("ABSENCE_WARNINGS",answer.query().records(),question);
   assertEquals(expected,answer.facts().get("warning"),question);
  }
  org.mockito.Mockito.verifyNoInteractions(model);
 }

 @Test void aPeopleCountDoesNotInheritPrivateWarningContext(){
  var users=org.mockito.Mockito.mock(com.campusai.mapper.UserMapper.class);
  var student=new com.campusai.user.entity.User();
  student.setId(4L);student.setSchoolId(1L);student.setStatus(1);student.setRole("STUDENT");
  org.mockito.Mockito.when(users.findById(4L)).thenReturn(student);
  var model=org.mockito.Mockito.mock(com.campusai.ai.client.AiModelClient.class);
  org.mockito.Mockito.when(model.chatStructured(org.mockito.ArgumentMatchers.anyList(),org.mockito.ArgumentMatchers.any()))
      .thenReturn(new com.campusai.ai.model.AiModelResult("synthetic","synthetic",
          "{\"clarification\":\"要查哪个班的待点名人数？\"}",10,10,20));
  var answers=new AttendanceAnswerService(f.teaching,f.context.getBean(TeachingAnalyticsService.class),users,model,id->{},
      org.mockito.Mockito.mock(com.campusai.ai.usage.AiUsageRecorder.class),f.json,service);
  var first=answers.ask(4,new AttendanceAnswerService.Request("我的旷课提醒",null,null,null,"合成学期"),null);
  var period=new AttendanceAnswerService.Period(LocalDate.parse(first.facts().get("from").toString()),
      LocalDate.parse(first.facts().get("to").toString()),"合成学期");
  var next=answers.ask(4,new AttendanceAnswerService.Request("还有多少人没点名",null,null,first.query(),
      null,"READ",null,period,"ATTENDANCE"),null);
  assertEquals("clarification",next.mode(),next.answer());
  assertTrue(next.facts().isEmpty());
  org.mockito.Mockito.verify(model).chatStructured(org.mockito.ArgumentMatchers.anyList(),org.mockito.ArgumentMatchers.any());
 }

 @Test void eachSemesterWarningStartsAtItsOwnThreshold(){
  f.db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods SMALLINT");
  f.now.set(Instant.parse("2026-12-21T04:00:00Z"));
  String course=createPeriodCourse("合成累计课程",ZhongdeBellSchedule.TERM,1,"11:55",15);
  var lessons=courseLessons(course);
  for(int threshold:List.of(10,20,30,40,50)){
   for(int missed:List.of(threshold-1,threshold)){
    f.db.update("UPDATE teaching_attendance SET status='UNKNOWN',absence_periods=NULL WHERE lesson_id IN (SELECT id FROM teaching_lessons WHERE course_id=?)",course);
    for(int index=0;index<missed/4;index++)f.set(lessons.get(index),f.own,"ABSENT");
    if(missed%4>0)f.db.update("UPDATE teaching_attendance SET status='ABSENT',absence_periods=? WHERE lesson_id=? AND student_id=?",missed%4,lessons.get(missed/4),f.own);
    var summary=service.absenceWarnings(4,ZhongdeBellSchedule.TERM);
    assertEquals(missed,summary.missedHours());
    assertEquals(missed/10,summary.reachedThresholds().size());
    assertEquals(missed==50?null:(missed/10+1)*10,summary.nextThreshold());
    if(threshold>=30){
     var filter=new AttendanceRegisterService.AbsenceFilter("SECRETARY",null,null,ZhongdeBellSchedule.TERM,f.classA,course,"");
     var report=service.absences(7,filter,new AttendanceRegisterService.AbsenceCriteria(threshold,null,false),0);
     assertEquals(missed>=threshold?1:0,report.total());
     if(missed>=threshold)assertEquals(missed,report.items().get(0).missedHours());
    }
   }
  }
  assertEquals(2,service.absenceWarnings(4,"合成学期").missedHours());
 }
 @Test void courseRatioUsesWholeTermWithFutureRowsAndChecksTeacherAndCapturedClassScope(){
  f.db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods SMALLINT");
  f.now.set(Instant.parse("2026-09-08T04:00:00Z"));
  var course=createPeriodCourse("合成比例课程",ZhongdeBellSchedule.TERM,1,"10:05",3);
  var days=courseLessons(course);
  f.set(days.get(0),f.own,"ABSENT");
  f.set(days.get(2),f.own,"ABSENT"); // A future mark never enters the numerator.
  var filter=new AttendanceRegisterService.AbsenceFilter("TEACHER",null,null,ZhongdeBellSchedule.TERM,f.classA,course,"");
  var ratio=new AttendanceRegisterService.AbsenceCriteria(null,3,false);
  assertEquals(0,service.absences(2,filter,ratio,0).total()); // 2/6 is exactly 1/3.
  f.now.set(Instant.parse("2026-09-15T04:00:00Z"));
  f.db.update("UPDATE teaching_attendance SET status='ABSENT',absence_periods=1 WHERE lesson_id=? AND student_id=?",days.get(1),f.own);
  var report=service.absences(2,filter,ratio,0);
  assertEquals(1,report.total());
  var result=report.items().get(0);
  assertEquals(f.own,result.studentId());
  assertEquals(3,result.missedHours());
  assertEquals(6,result.courses().get(0).scheduledHours());
  assertEquals(2,result.absentLessons());
  var records=service.absenceRecords(2,filter,f.own,0);
  assertEquals(2,records.total());
  assertEquals(List.of(1,2),records.items().stream().map(AttendanceRegisterService.AbsenceRecord::absenceHours).toList());
  var day=LocalDate.of(2026,9,14);
  var oneDay=new AttendanceRegisterService.AbsenceFilter("TEACHER",day,day,"",f.classA,course,"");
  assertEquals(0,service.absences(2,oneDay,ratio,0).total());
  assertEquals(404,assertThrows(ResponseStatusException.class,()->service.absences(3,
     new AttendanceRegisterService.AbsenceFilter("TEACHER",day,day,"","",course,""),ratio,0)).getStatusCode().value());
  var leader=new AttendanceRegisterService.AbsenceFilter("SECRETARY",null,null,ZhongdeBellSchedule.TERM,"","","");
  assertEquals(404,assertThrows(ResponseStatusException.class,()->service.absenceRecords(7,leader,f.other,0)).getStatusCode().value());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.absences(4,leader,ratio,0)).getStatusCode().value());
 }
 @Test void splitTeachingCodeUsesTheWholeCourseAndStrictFractions()throws Exception{
  f.db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods SMALLINT");
  for(String file:List.of("2026-11-03-zhongde-intake.sql","2026-11-03-zhongde-source-catalog.sql"))
   for(String statement:Files.readString(Path.of("../deploy/migrations/"+file)).split(";"))if(!statement.isBlank())f.db.execute(statement);
  service=new AttendanceRegisterService(f.db,f.teaching,f.clock,new TeachingAnalyticsService(f.db,f.teaching,true));
  String monday=createPeriodCourse("合成分段课程",ZhongdeBellSchedule.TERM,1,"11:55",2);
  String friday=createPeriodCourse("合成分段课程",ZhongdeBellSchedule.TERM,5,"11:55",4);
  for(String course:List.of(monday,friday))f.db.update("INSERT INTO teaching_intake_candidates(id,school_id,class_id,course,teaching_code,teacher_label,weekday,first_period,last_period,weeks,room,published_course_id) VALUES(?,1,?,'合成分段课程','SYN.01','合成教师',1,1,4,'1-4','合成教室',?)",UUID.randomUUID().toString(),f.classA,course);
  var days=courseLessons(monday);
  f.db.update("UPDATE teaching_lessons SET cancelled=TRUE WHERE id=?",courseLessons(friday).get(3));
  f.set(days.get(0),f.own,"ABSENT");
  var first=service.absenceWarnings(4,ZhongdeBellSchedule.TERM).courses().get(0);
  assertEquals(20,first.scheduledHours());
  assertNull(first.exceededDenominator()); // Exactly 1/5.
  for(int second:List.of(1,2,3)){
   f.db.update("UPDATE teaching_attendance SET status='ABSENT',absence_periods=? WHERE lesson_id=? AND student_id=?",second,days.get(1),f.own);
   var summary=service.absenceWarnings(4,ZhongdeBellSchedule.TERM);
   assertEquals(1,summary.courses().size());
   assertEquals(4+second,summary.missedHours());
   assertEquals(6-second,summary.courses().get(0).exceededDenominator());
  }
  f.set(courseLessons(friday).get(0),f.own,"ABSENT");
  var grouped=service.absenceWarnings(4,ZhongdeBellSchedule.TERM).courses().get(0);
  var records=service.ownWarningRecords(4,ZhongdeBellSchedule.TERM,grouped.courseId(),0);
  assertEquals(3,records.total());
  assertEquals(grouped.missedHours(),records.items().stream().mapToInt(row->row.absenceHours()).sum());
  assertTrue(records.items().stream().anyMatch(row->row.lessonId().equals(courseLessons(friday).get(0))));
  f.db.update("UPDATE teaching_lessons SET ends_at=? WHERE id=?",java.sql.Timestamp.from(Instant.parse("2026-09-07T03:56:00Z")),days.get(0));
  var incomplete=service.absenceWarnings(4,ZhongdeBellSchedule.TERM);
  assertEquals(1,incomplete.unknownAbsentLessons());
  assertNull(incomplete.courses().get(0).scheduledHours());
  assertNull(incomplete.courses().get(0).exceededDenominator());
 }
 @Test void personalWarningDetailsUseAnAuthorizedReplacementAndIgnoreUnselectedCourses()throws Exception{
  for(String statement:Files.readString(Path.of("../deploy/migrations/2026-10-18-teaching-lesson-changes.sql")).split(";"))
   if(!statement.isBlank())f.db.execute(statement);
  f.now.set(Instant.parse("2026-09-12T04:00:00Z"));
  String original=createPeriodCourse("合成主专业课程",ZhongdeBellSchedule.TERM,1,"10:05",1);
  String replacement=createPeriodCourse("合成主专业课程",ZhongdeBellSchedule.TERM,3,"10:05",1);
  String minor=createPeriodCourse("合成微专业课程",ZhongdeBellSchedule.TERM,5,"10:05",1);
  String oldLesson=courseLessons(original).get(0),newLesson=courseLessons(replacement).get(0),minorLesson=courseLessons(minor).get(0);
  f.db.update("UPDATE teaching_lessons SET cancelled=TRUE WHERE id=?",oldLesson);
  f.db.update("""
          INSERT INTO teaching_lesson_changes(school_id,request_id,actor_id,old_lesson_id,new_lesson_id,new_course_id,
            request_hash,old_revision,revision,reason,receipt_json,recorded_at)
          VALUES(1,?,2,?,?,?,'fixture',0,1,'合成调课','{}',CURRENT_TIMESTAMP)
          """,UUID.randomUUID().toString(),oldLesson,newLesson,replacement);
  f.set(newLesson,f.own,"ABSENT");
  f.set(minorLesson,f.own,"EXCUSED");
  var warning=service.absenceWarnings(4,ZhongdeBellSchedule.TERM);
  assertEquals(2,warning.missedHours());
  assertEquals(List.of(replacement),warning.courses().stream().map(course->course.courseId()).toList());
  var details=service.ownWarningRecords(4,ZhongdeBellSchedule.TERM,replacement,0);
  assertEquals(List.of(newLesson),details.items().stream().map(row->row.lessonId()).toList());
  assertEquals(0,service.ownWarningRecords(4,ZhongdeBellSchedule.TERM,minor,0).total());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.ownWarningRecords(2,ZhongdeBellSchedule.TERM,replacement,0)).getStatusCode().value());
 }
 @Test void warningSeparatesStartedUnmarkedSegmentsFromVerifiedAbsenceHours()throws Exception{
  f.db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods SMALLINT");
  for(String statement:Files.readString(Path.of("../deploy/migrations/2026-11-13-roll-call-segments.sql")).split(";"))
   if(!statement.isBlank())f.db.execute(statement);
  f.now.set(Instant.parse("2026-09-01T04:00:00Z"));
  String term=ZhongdeBellSchedule.TERM;
  String main=createPeriodCourse("合成主专业连堂",term,1,"11:55",3);
  String micro=UUID.randomUUID().toString();
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(
      new TeachingService.CourseInput(micro,f.classB,2L,"合成微专业课程",term,
          LocalDate.of(2026,9,7),2,"08:30","10:05",List.of(1,2),"合成教室"),"合成微专业组",List.of(f.own)));
  var mainLessons=courseLessons(main);
  var microLessons=courseLessons(micro);
  assertEquals(6,mainLessons.size());
  f.now.set(Instant.parse("2026-09-16T04:00:00Z"));
  f.db.update("UPDATE teaching_attendance SET status='ABSENT',absence_periods=1 WHERE lesson_id=? AND student_id=?",
      mainLessons.get(0),f.own);
  f.set(mainLessons.get(2),f.own,"EXCUSED");
  f.db.update("UPDATE teaching_lessons SET cancelled=TRUE WHERE id=?",mainLessons.get(3));
  f.set(mainLessons.get(5),f.own,"ABSENT");
  f.db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?",microLessons.get(1),f.own);

  var warning=service.absenceWarnings(4,term);
  assertEquals(2,warning.unmarkedLessons());
  assertEquals(1,warning.missedHours());
  assertEquals(0,warning.unknownAbsentLessons());
  assertEquals(10,warning.nextThreshold());
  assertEquals(1,warning.courses().size());
  assertEquals(main,warning.courses().get(0).courseId());
  assertEquals(10,warning.courses().get(0).scheduledHours());
  assertEquals(List.of(1),service.ownWarningRecords(4,term,main,0).items().stream()
      .map(AttendanceRegisterService.AbsenceRecord::absenceHours).toList());

  f.set(mainLessons.get(1),f.own,"ON_TIME");
  f.set(microLessons.get(0),f.own,"ON_TIME");
  var after=service.absenceWarnings(4,term);
  assertEquals(0,after.unmarkedLessons());
  assertEquals(warning.missedHours(),after.missedHours());
 }
 String createPeriodCourse(String name,String semester,int weekday,String end,int weeks){
  String course=UUID.randomUUID().toString();
  f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classA,2L,name,semester,LocalDate.of(2026,9,7),weekday,"08:30",end,java.util.stream.IntStream.rangeClosed(1,weeks).boxed().toList(),"合成教室"),"合成甲班",List.of(f.own)));
  return course;
 }
 List<String> courseLessons(String course){
  return f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course);
 }


 @Test void anApplicantWhoIsTheOnlyCounselorCannotCreateAnUnreviewableLeave(){
  f.db.update("UPDATE teaching_grants SET user_id=4 WHERE view_role='COUNSELOR'");
  f.db.update("INSERT INTO teaching_identities(id,school_id,user_id,requested_role,status,revision,reason,requested_at,reviewed_at) VALUES(?,1,4,'COUNSELOR','APPROVED',0,'合成双重身份',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",UUID.randomUUID().toString());
  String id=UUID.randomUUID().toString();var request=new AttendanceCorrectionService.Request(id,0,"EXCUSED","合成请假","LEAVE","PERSONAL");
  assertEquals(409,assertThrows(ResponseStatusException.class,()->corrections.request(4,f.lesson,request)).getStatusCode().value());
  assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests WHERE id=?",Integer.class,id));
  f.db.update("INSERT INTO teaching_grants(school_id,user_id,view_role,scope_key) VALUES(1,6,'COUNSELOR',?)",f.classA);
  corrections.request(4,f.lesson,request,LeaveEvidenceFixtures.files());assertTrue(corrections.reviewPreview(6,f.lesson,"COUNSELOR",id).canReview());assertFalse(corrections.reviewPreview(4,f.lesson,"COUNSELOR",id).canReview());
 }
 @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"ABSENT","EXCUSED"})
 void counselorApprovalAfterTeacherRollCallUsesTheLatestMarkAndLocksApprovedLeave(String laterStatus){
   String lesson=f.lesson;
   var initial=f.teaching.detail(4,"STUDENT",lesson);String id=UUID.randomUUID().toString();
   corrections.request(4,lesson,new AttendanceCorrectionService.Request(id,initial.lesson().revision(),"EXCUSED","合成事假","LEAVE","PERSONAL"),LeaveEvidenceFixtures.files());
   if("EXCUSED".equals(laterStatus))f.set(lesson,f.own,"EXCUSED"); // Historical manual leave.
   else f.teaching.mark(2,lesson,new TeachingService.RollCall(initial.lesson().revision(),List.of(new TeachingService.Mark(f.own,laterStatus)),"合成教师先点名",false));
   var marked=f.teaching.detail(2,"TEACHER",lesson);
   var preview=corrections.reviewPreview(6,lesson,"COUNSELOR",id);assertEquals(marked.lesson().revision(),preview.lessonRevision());assertEquals("合成甲班",preview.className());
   assertEquals("APPROVED",corrections.review(6,lesson,id,new AttendanceCorrectionService.Review(preview.lessonRevision(),true,"同意请假","COUNSELOR")).status());
   var detail=f.teaching.detail(2,"TEACHER",lesson);var entry=detail.entries().stream().filter(e->e.studentId().equals(f.own)).findFirst().orElseThrow();assertEquals("EXCUSED",entry.status());assertTrue(entry.leaveApproved());
   assertEquals(409,assertThrows(ResponseStatusException.class,()->f.teaching.mark(2,lesson,new TeachingService.RollCall(detail.lesson().revision(),List.of(new TeachingService.Mark(f.own,"ABSENT")),"不能覆盖获批请假",false))).getStatusCode().value());
 }
 @Test void onlyResponsibleCounselorCanApproveAnOnlineLeaveRequest() {
  var lesson=f.teaching.detail(2,"TEACHER",f.lesson).lesson();
  int revision=lesson.revision();
  var mark=new TeachingService.RollCall(revision,List.of(new TeachingService.Mark(f.own,"EXCUSED")),"合成线下请假",false);
  assertEquals(503,assertThrows(ResponseStatusException.class,()->f.teaching.mark(2,f.lesson,mark)).getStatusCode().value());
  assertEquals(400,assertThrows(ResponseStatusException.class,()->corrections.request(4,f.lesson,
      new AttendanceCorrectionService.Request(UUID.randomUUID().toString(),revision,"EXCUSED","合成绕过","CORRECTION"))).getStatusCode().value());
  String id=UUID.randomUUID().toString();
  f.db.update("INSERT INTO teaching_attendance_requests(id,school_id,lesson_id,student_id,requester_id,observed_revision,old_status,requested_status,reason,created_at,request_kind) VALUES(?,1,?,?,4,?,'ON_TIME','EXCUSED','历史申请',?,'CORRECTION')",
      id,f.lesson,f.own,revision,java.sql.Timestamp.from(f.clock.instant()));
  assertEquals(0,corrections.inbox(2,"TEACHER","PENDING",0,20).total());
  assertFalse(corrections.reviewPreview(2,f.lesson,"TEACHER",id).canReview());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->corrections.reviewPreview(7,f.lesson,"SECRETARY",id)).getStatusCode().value());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->corrections.review(2,f.lesson,id,new AttendanceCorrectionService.Review(revision,true,"无权批准","TEACHER"))).getStatusCode().value());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->corrections.review(7,f.lesson,id,new AttendanceCorrectionService.Review(revision,true,"无权批准","SECRETARY"))).getStatusCode().value());
  var pending=corrections.inbox(6,"COUNSELOR","PENDING",0,20,"UNSPECIFIED","LEAVE",null,null,"");
  assertEquals(1,pending.total());assertTrue(pending.items().get(0).canReview());
  assertEquals("APPROVED",corrections.review(6,f.lesson,id,new AttendanceCorrectionService.Review(revision,true,"同意请假","COUNSELOR")).status());
  assertTrue(f.teaching.detail(4,"STUDENT",f.lesson).entries().get(0).leaveApproved());
 }
 @Test @Timeout(1200) @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="REGISTER_PREVIEW",matches="true")
 void browserPreviewWithRealSyntheticBusinessServices()throws Exception{
  f.db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods SMALLINT");
  f.db.update("UPDATE teaching_lessons SET ends_at=? WHERE id=?",java.sql.Timestamp.from(Instant.parse("2026-11-04T03:55:00Z")),f.lesson);
  String course=UUID.randomUUID().toString();f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classA,2L,"学期测试课程","2026-2027学年第1学期",LocalDate.of(2026,9,7),1,"08:30","10:05",List.of(1,5,10,20),"合成教室"),"合成甲班",List.of(f.own,f.unregistered)));
  var registerMvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new AttendanceRegisterController(service,new AttendanceRegisterWriter(),f.json)).setControllerAdvice(new com.campusai.exception.GlobalExceptionHandler()).build();
  var model=org.mockito.Mockito.mock(com.campusai.ai.client.AiModelClient.class);
  var users=org.mockito.Mockito.mock(com.campusai.mapper.UserMapper.class);
  org.mockito.Mockito.when(users.findById(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call->{long actor=call.getArgument(0);var u=new com.campusai.user.entity.User();u.setId(actor);u.setSchoolId(1L);u.setStatus(1);u.setRole(actor==1?"ADMIN":"STUDENT");return u;});
  org.mockito.Mockito.when(model.chatStructured(org.mockito.ArgumentMatchers.anyList(),org.mockito.ArgumentMatchers.any())).thenAnswer(call->{
   java.util.List<com.campusai.ai.model.AiChatMessage> messages=call.getArgument(0);String question=messages.get(1).content();boolean leave=question.contains("假");String content=f.json.writeValueAsString(Map.of("view","AUTO","className","","student","","teacher","","course","","grouping","SUMMARY","metric",leave?"EXCUSED":"ALL","records",leave?"LEAVE_REQUESTS":"ATTENDANCE","requestState","ALL","leaveType",question.contains("病假")?"SICK":"ALL"));
   return new com.campusai.ai.model.AiModelResult("deepseek","synthetic",content,100,100,200);
  });
  var answers=new AttendanceAnswerService(f.teaching,f.context.getBean(TeachingAnalyticsService.class),users,model,id->{},org.mockito.Mockito.mock(com.campusai.ai.usage.AiUsageRecorder.class),f.json,service);
  var stop=new java.util.concurrent.CountDownLatch(1);var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
  server.createContext("/",exchange->{try{
   String path=exchange.getRequestURI().getPath();byte[] bytes;int status=200;String type="application/json";
   if(path.equals("/qa/stop")){stop.countDown();bytes="{}".getBytes();}
   else if(path.equals("/qa/meta")){var actors=new LinkedHashMap<String,Object>();for(var entry:Map.of("teacher",2L,"student",4L,"counselor",6L,"secretary",7L).entrySet())actors.put(entry.getKey(),Map.of("token",f.tokens.get(entry.getValue()),"user",Map.of("id",entry.getValue(),"schoolId",1,"role","STUDENT","status",1,"username","synthetic-"+entry.getKey(),"nickname","合成"+entry.getKey())));bytes=f.json.writeValueAsBytes(Map.of("actors",actors,"lesson",f.lesson,"semester","2026-2027学年第1学期","course",course,"future",f.future,"syntheticOnly",true));}
   else{
    String token=Objects.toString(exchange.getRequestHeaders().getFirst("Authorization"),"").replace("Bearer ","");Long user=f.tokens.entrySet().stream().filter(e->e.getValue().equals(token)).map(Map.Entry::getKey).findFirst().orElse(null);
    if(user==null){status=401;bytes="{}".getBytes();}
    else if(path.equals("/api/teaching/attendance/ask/stream")){
     var body=f.json.readValue(exchange.getRequestBody().readNBytes(100001),AttendanceAnswerService.Request.class);var events=new StringBuilder();
     try{var result=answers.ask(user,body,delta->events.append("event: delta\ndata: ").append(f.json.writeValueAsString(Map.of("content",delta))).append("\n\n"));events.append("event: done\ndata: ").append(f.json.writeValueAsString(result)).append("\n\n");}
     catch(ResponseStatusException denied){events.append("event: error\ndata: ").append(f.json.writeValueAsString(Map.of("status",denied.getStatusCode().value(),"message",Objects.toString(denied.getReason(),"查询未完成")))).append("\n\n");}
     type="text/event-stream";bytes=events.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
    else{
     var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(exchange.getRequestMethod()),exchange.getRequestURI());exchange.getRequestHeaders().forEach((key,values)->{if(!key.equalsIgnoreCase("Origin"))request.header(key,values.toArray());});request.header("Origin","http://localhost:5173");request.content(exchange.getRequestBody().readNBytes(100001));request.requestAttr("currentUserId",user);
     var response=(path.startsWith("/api/teaching/register/")?registerMvc:f.mvc).perform(request).andReturn().getResponse();status=response.getStatus();bytes=response.getContentAsByteArray();if(response.getContentType()!=null)type=response.getContentType();for(String header:response.getHeaderNames())if(!header.equalsIgnoreCase("Content-Length"))exchange.getResponseHeaders().set(header,response.getHeader(header));
    }
   }
   exchange.getResponseHeaders().set("Content-Type",type);exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);
  }catch(Exception error){byte[] bytes="{\"message\":\"合成流程调用失败\"}".getBytes();exchange.sendResponseHeaders(500,bytes.length);exchange.getResponseBody().write(bytes);}finally{exchange.close();}});
  server.start();Files.createDirectories(Path.of("../.local"));Files.writeString(Path.of("../.local/register-preview.json"),f.json.writeValueAsString(Map.of("port",server.getAddress().getPort(),"syntheticOnly",true)));System.out.println("REGISTER_SYNTHETIC_READY");try{stop.await(18,java.util.concurrent.TimeUnit.MINUTES);}finally{server.stop(0);}
 }

}
