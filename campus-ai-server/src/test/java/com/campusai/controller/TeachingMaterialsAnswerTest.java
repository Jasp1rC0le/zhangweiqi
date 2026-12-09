package com.campusai.controller;

import com.campusai.teaching.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(30) class TeachingMaterialsAnswerTest {
 TeachingAnalyticsHttpTest f;AttendanceRegisterService service;
 @BeforeEach void setup()throws Exception{f=new TeachingAnalyticsHttpTest();f.setup();service=new AttendanceRegisterService(f.db,f.teaching,f.clock);}
 @AfterEach void close()throws Exception{f.close();}
 AttendanceRegisterService.Filter filter(String view,String search){return new AttendanceRegisterService.Filter(view,LocalDate.of(2026,11,2),LocalDate.of(2026,11,12),"",null,null,List.of(),"ALL","ALL",search,true);}
 Map<String,Object> read(long actor,String view,String type,String group,String student){return service.materials(actor,filter(view,student),type,group,"","");}
 @SuppressWarnings("unchecked") long count(Map<String,Object> result,String key){return ((Number)((Map<String,Object>)result.get("summary")).get(key)).longValue();}
 @Test void directoryCountsPeopleOnceWithinEachActualRoleIncludingUnregisteredStudents(){
  for(var role:Map.of(1L,"ADMIN",2L,"TEACHER",6L,"COUNSELOR",7L,"SECRETARY",4L,"STUDENT").entrySet()){
   var result=read(role.getKey(),role.getValue(),"DIRECTORY","SUMMARY","");
   assertEquals(role.getKey()==4?1:role.getKey()==6||role.getKey()==7?3:4,count(result,"students"));assertTrue(result.get("coverage").toString().contains("已接入"));
  }
  var result=read(7,"SECRETARY","DIRECTORY","STUDENTS","");assertEquals(3,((Number)result.get("rowTotal")).intValue());assertFalse(result.toString().contains("B-1"));assertTrue(result.toString().contains("合成未注册"));
 }
 @Test void directoryCanGroupAllFourTypesAndDoesNotTreatEveryLessonAsOneStudent(){
  for(String group:List.of("CLASSES","STUDENTS","TEACHERS","LESSONS")){var result=read(7,"SECRETARY","DIRECTORY",group,"");assertEquals(group,result.get("rowKind"));assertEquals(3,count(result,"students"));assertFalse(result.get("rows").toString().contains(f.own));}
  assertEquals(1,count(read(7,"SECRETARY","DIRECTORY","TEACHERS",""),"teacher_archives"));
 }
 @Test void formalCalendarIncludesFutureAndReadsLatestRoomWithoutLeakingOtherClassMembers(){
  var result=read(7,"SECRETARY","CALENDAR","LESSONS","");assertEquals(3,((Number)result.get("rowTotal")).intValue());assertTrue(result.get("rows").toString().contains("2026-11-11"));assertFalse(result.toString().contains("合成乙班"));
  f.db.update("UPDATE teaching_courses SET room='已更新的教室' WHERE id=?",f.course);assertTrue(read(4,"STUDENT","CALENDAR","LESSONS","").get("rows").toString().contains("已更新的教室"));
  f.db.update("UPDATE teaching_lessons SET cancelled=TRUE WHERE id=?",f.future);assertEquals(2,((Number)read(7,"SECRETARY","CALENDAR","LESSONS","").get("rowTotal")).intValue());
 }
 @Test void unknownStudentAndLiteralWildcardsNeverBroadenToAllCourses(){
  assertEquals(0,((Number)read(7,"SECRETARY","CALENDAR","LESSONS","B-1").get("rowTotal")).intValue());
  assertEquals(0,((Number)service.materials(7,filter("SECRETARY",""),"DIRECTORY","STUDENTS","% OR 1=1","").get("rowTotal")).intValue());
  assertEquals(0,((Number)service.materials(7,filter("SECRETARY",""),"CALENDAR","LESSONS","","%_").get("rowTotal")).intValue());
 }
 @Test void ambiguousNamesNeedStudentNumberAndForgedViewsFail(){
  f.db.update("UPDATE teaching_students SET name='合成甲' WHERE id=?",f.unregistered);
  assertEquals(400,assertThrows(ResponseStatusException.class,()->read(7,"SECRETARY","CALENDAR","LESSONS","合成甲")).getStatusCode().value());
  assertEquals(3,((Number)read(7,"SECRETARY","CALENDAR","LESSONS","A-1").get("rowTotal")).intValue());
  assertEquals(403,assertThrows(ResponseStatusException.class,()->read(4,"SECRETARY","DIRECTORY","STUDENTS","")).getStatusCode().value());
  assertEquals(0,count(read(9,"ADMIN","DIRECTORY","STUDENTS",""),"students"));
 }
 @Test void sourceTeacherArchiveSurvivesAnUnboundWebsiteAccount()throws Exception{
  for(String file:List.of("2026-11-03-zhongde-intake.sql","2026-11-03-zhongde-source-catalog.sql"))for(String sql:java.nio.file.Files.readString(java.nio.file.Path.of("../deploy/migrations/"+file)).split(";"))if(!sql.isBlank())f.db.execute(sql);
  String candidate=UUID.randomUUID().toString();f.db.update("INSERT INTO teaching_intake_candidates(id,school_id,class_id,course,teaching_code,teacher_label,weekday,first_period,last_period,weeks,room) VALUES(?,1,?,'合成课程','SYN.1','合成原表教师',3,1,2,'9-10','原表教室')",candidate,f.classA);
  f.db.update("INSERT INTO teaching_staff_candidates(id,school_id,label,kind) VALUES(?,1,'合成原表教师','TEACHER')",UUID.randomUUID().toString());
  f.db.update("INSERT INTO teaching_source_publications(candidate_id,school_id,course_id,class_id,evidence_ref) VALUES(?,1,?,?,'合成来源')",candidate,f.course,f.classA);f.db.update("UPDATE teaching_courses SET teacher_id=NULL WHERE id=?",f.course);
  service=new AttendanceRegisterService(f.db,f.teaching,f.clock,new TeachingAnalyticsService(f.db,f.teaching,true));
  var teachers=read(7,"SECRETARY","DIRECTORY","TEACHERS","");assertEquals(2,count(teachers,"teacher_archives"));assertEquals(1,count(teachers,"linked_accounts"));assertTrue(teachers.get("rows").toString().contains("合成原表教师"));
  assertTrue(service.materials(7,filter("SECRETARY",""),"CALENDAR","LESSONS","","合成原表教师").get("rows").toString().contains("合成原表教师"));
 }
}
