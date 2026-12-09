package com.campusai.timetable;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class SchoolAcademicPersistenceTest {
 @Test void academicSaveChecksSchoolSessionAndRevisionBeforeWriting(){
  var db=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:academic_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
  db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,status INT)");db.execute("INSERT INTO users VALUES(101,1,1)");
  db.execute("CREATE TABLE student_course_schedule_versions(user_id BIGINT PRIMARY KEY,revision INT)");
  db.execute("CREATE TABLE student_course_schedules(user_id BIGINT PRIMARY KEY,revision INT,semester VARCHAR(100),first_monday DATE,remind_days INT,courses_json TEXT,imported_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,checked_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
  var service=new CourseScheduleService(db,new ObjectMapper());var input=new CourseScheduleService.Input(0,"合成学期",LocalDate.of(2026,12,21),7,List.of(new CourseScheduleService.Course("晚课",5,"18:20","21:25",List.of(1,2,3),"F1-110")));
  assertEquals(403,assertThrows(ResponseStatusException.class,()->service.saveAcademicImported(101L,input,2,()->true)).getStatusCode().value());
  assertEquals(401,assertThrows(ResponseStatusException.class,()->service.saveAcademicImported(101L,input,1,()->false)).getStatusCode().value());assertNull(service.get(101L).schedule());
  assertEquals(List.of(1,2,3),service.saveAcademicImported(101L,input,1,()->true).schedule().courses().get(0).weeks());
  assertEquals(409,assertThrows(ResponseStatusException.class,()->service.saveAcademicImported(101L,input,1,()->true)).getStatusCode().value());assertEquals(1,service.get(101L).schedule().revision());
 }
}
