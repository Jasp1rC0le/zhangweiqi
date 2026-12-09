package com.campusai.timetable;

import com.campusai.mapper.UserMapper;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StudentAcademicRecordsServiceTest {
    JdbcTemplate jdbc;
    ObjectMapper json;
    SchoolAcademicClient client;
    UserMapper users;
    StudentAcademicRecordsService service;

    @BeforeEach
    void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:academic" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        json = new ObjectMapper();
        jdbc.execute("CREATE TABLE users(id BIGINT PRIMARY KEY, school_id BIGINT, role VARCHAR(16), status INT)");
        jdbc.update("INSERT INTO users VALUES(10, 1, 'STUDENT', 1)");
        jdbc.update("INSERT INTO users VALUES(11, 1, 'STUDENT', 1)");
        for (String stmt : Files.readString(Path.of("../deploy/migrations/2026-12-09-student-academic-exams-grades.sql")).split(";")) {
            if (!stmt.isBlank()) jdbc.execute(stmt);
        }
        client = mock(SchoolAcademicClient.class);
        users = mock(UserMapper.class);
        User u10 = new User(); u10.setId(10L); u10.setSchoolId(1L); u10.setStatus(1);
        when(users.findById(10L)).thenReturn(u10);
        service = new StudentAcademicRecordsService(jdbc, json, client, users, 1L);
    }

    @Test
    void syncsOfficialExamsAndGradesWithSubScoresAndIsolatesByOwner() throws Exception {
        when(client.login("20240001", "pass")).thenReturn(json.readTree("""
                {
                  "token": "tok-1",
                  "secret": "sec-1",
                  "user_info": { "biz_type_infos": [ { "id": "2" } ] }
                }
                """));
        when(client.call(eq("/common/get-semester"), anyMap(), eq("sec-1"), eq("tok-1"))).thenReturn(json.readTree("""
                {
                  "cur_semester_id": "20261",
                  "semesters": [
                    { "id": "20261", "name": "2026-2027 第一学期", "start_date": "2026-09-07", "end_date": "2027-01-20" },
                    { "id": "20252", "name": "2025-2026 第二学期", "start_date": "2026-03-02", "end_date": "2026-07-10" }
                  ]
                }
                """));
        when(client.call(eq("/student/exam/schedule/lesson/get-exam-tasks"), anyMap(), eq("sec-1"), eq("tok-1"))).thenReturn(json.readTree("""
                [
                  {
                    "course_name": "计算机原理与组成",
                    "exam_type_name": "期末考试",
                    "date": "2026-12-12",
                    "time_start": "09:00",
                    "time_end": "11:00",
                    "place_name": "F2-418 (18号)",
                    "finished": false
                  },
                  {
                    "course_name": "概率论与数理统计",
                    "exam_type_name": "期末考试",
                    "date": "2026-12-15",
                    "time_start": "14:00",
                    "time_end": "16:00",
                    "place_name": "D-210 (09号)",
                    "finished": false
                  }
                ]
                """));
        when(client.call(eq("/student/exam/grade/get-grades"), anyMap(), eq("sec-1"), eq("tok-1"))).thenReturn(json.readTree("""
                {
                  "total_gp": "3.78",
                  "total_credits": "22.5",
                  "semester_lessons": [
                    {
                      "id": "20261",
                      "semester_gp": "3.85",
                      "semester_credits": "12.0",
                      "lessons": [
                        {
                          "id": "L1",
                          "course_name": "Python程序设计",
                          "course_credit": "3.0",
                          "course_gp": "4.0",
                          "score_text": "94",
                          "passed": "true",
                          "exam_grades": [
                            { "type": "平时成绩", "score_text": "96", "passed": "true" },
                            { "type": "期末成绩", "score_text": "92", "passed": "true" }
                          ]
                        }
                      ]
                    }
                  ]
                }
                """));

        var res = service.sync(10L, "20240001", "pass", () -> true);
        assertTrue(res.warnings().isEmpty());
        assertEquals("2026-2027 第一学期", res.records().exams().semesterName());
        assertEquals(2, res.records().exams().items().size());
        assertEquals("计算机原理与组成", res.records().exams().items().get(0).courseName());
        assertEquals("F2-418 (18号)", res.records().exams().items().get(0).place());

        assertEquals("3.78", res.records().grades().totalGp());
        assertEquals("22.5", res.records().grades().totalCredits());
        assertEquals(1, res.records().grades().semesters().size());
        var sem = res.records().grades().semesters().get(0);
        assertEquals("2026-2027 第一学期", sem.semesterName());
        assertEquals(1, sem.courses().size());
        assertEquals("94", sem.courses().get(0).scoreText());
        assertEquals(2, sem.courses().get(0).details().size());

        // Strict owner isolation: user 11 sees empty records
        var other = service.read(11L);
        assertTrue(other.exams().items().isEmpty());
        assertTrue(other.grades().semesters().isEmpty());
    }
}
