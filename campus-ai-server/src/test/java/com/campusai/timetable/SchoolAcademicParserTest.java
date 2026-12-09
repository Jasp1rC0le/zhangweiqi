package com.campusai.timetable;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class SchoolAcademicParserTest {
 final ObjectMapper json=new ObjectMapper();
 SchoolAcademicParser.Semester term(){return SchoolAcademicParser.semester(json.readTree("{\"cur_semester_id\":\"new\",\"semesters\":[{\"id\":\"old\"},{\"id\":\"new\",\"name\":\"跨年学期\",\"start_date\":\"2026-12-21\",\"end_date\":\"2027-01-10\"}]}"),LocalDate.of(2026,11,4));}
 @Test void currentSemesterDoesNotRequireHistoricDates(){assertEquals("new",term().id());assertEquals(LocalDate.of(2026,12,21),term().monday());assertEquals(LocalDate.of(2027,1,10),term().end());}
 @Test void dailyLessonsRetainRoomsTeachersAndSpecialEveningTimes(){var t=term();var data=json.readTree("{\"data\":{\"day_lessons\":[{\"date\":\"2026-12-25\",\"lessons\":[{\"course_name\":\"数字影视编导与制作\",\"start_unit\":9,\"end_unit\":12,\"start_time\":\"18:20:00\",\"end_time\":\"21:25:00\",\"rooms\":[{\"name\":\"综合教学楼(F1座)F1-110\"},{\"name\":\"F1-111\"}],\"teachers\":[{\"name\":\"合成甲\"},{\"name\":\"合成乙\"}]}]}]}}");var row=SchoolAcademicParser.week(data,t,t.start(),t.start().plusDays(6)).get(0);assertEquals("21:25",row.endTime());assertNull(row.startPeriod());assertEquals("综合教学楼(F1座)F1-110、F1-111",row.room());assertEquals("合成甲、合成乙",row.teacher());assertEquals(List.of(1),row.weeks());}
 @Test void sundayPeriodCoursesCrossYearExactly(){var t=term();var row=SchoolAcademicParser.week(json.readTree("[{\"name\":\"晚课\",\"weekday\":7,\"section_text\":\"第11—12节\",\"classroom\":\"G座二层舞蹈室\"}]"),t,LocalDate.of(2026,12,28),LocalDate.of(2027,1,3)).get(0);assertEquals(11,row.startPeriod());assertEquals(12,row.endPeriod());assertEquals(List.of(2),row.weeks());assertEquals(7,row.weekday());}
 @Test void mergedWeeksDoNotHideChangedClassrooms(){var rows=new ArrayList<CourseScheduleService.Course>();for(int w:List.of(1,2,3))rows.add(new CourseScheduleService.Course("数学",1,"08:30","10:05",List.of(w),"D-109"));rows.add(rows.get(0));rows.add(new CourseScheduleService.Course("数学",1,"08:30","10:05",List.of(3),"D-110"));var merged=SchoolAcademicParser.merge(rows);assertEquals(2,merged.size());assertEquals(List.of(1,2,3),merged.get(0).weeks());assertEquals("D-110",merged.get(1).room());}
 @Test void unknownShapeAndMissingDateAreNotEmptyWeeks(){var t=term();for(String raw:List.of("{}","[{\"name\":\"数学\",\"start_unit\":1}]","[{\"name\":\"数学\",\"date\":\"2026-12-28\",\"start_unit\":1}]","[{\"name\":\"数学\",\"date\":\"2026-12-21\",\"weekday\":2,\"start_unit\":1}]"))assertThrows(ResponseStatusException.class,()->SchoolAcademicParser.week(json.readTree(raw),t,t.start(),t.start().plusDays(6)));assertTrue(SchoolAcademicParser.week(json.readTree("{\"lessons\":[]}"),t,t.start(),t.start().plusDays(6)).isEmpty());}
 @Test void profileReturnsOnlyWhitelistedBasicFields(){var p=SchoolAcademicParser.profile(json.readTree("{\"user_name\":\"合成姓名\",\"user_code\":\"123\",\"id_card\":\"must-not-return\"}"),json.readTree("[{\"content\":[{\"title\":\"班级\",\"content\":\"合成一班\"},{\"title\":\"手机号\",\"content\":\"must-not-return\"}]}]"));assertEquals("合成一班",p.className());assertFalse(p.toString().contains("must-not-return"));}
 @Test void blankDetailFieldsDoNotEraseAuthenticatedLoginValues() {
  var login=json.readTree("""
    {"user_name":"合成姓名","user_code":"123","depart_name":"合成学院","class_name":"合成班"}
    """);
  var details=json.readTree("""
    [{"content":[{"title":"姓名","content":""},{"title":"学号","content":null},
    {"title":"学院","content":" "},{"title":"行政班","content":""}]}]
    """);
  assertEquals(new SchoolAcademicParser.Profile("合成姓名","123","合成学院","合成班"),
      SchoolAcademicParser.profile(login,details));
 }
}
