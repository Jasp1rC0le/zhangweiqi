package com.campusai.timetable;

import com.campusai.user.entity.User;
import com.campusai.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmptyClassroomServiceTest {
    JdbcTemplate jdbc;
    ObjectMapper json;
    SchoolAcademicClient client;
    UserMapper users;
    EmptyClassroomService service;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:empty_rooms_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        json = new ObjectMapper();
        client = mock(SchoolAcademicClient.class);
        users = mock(UserMapper.class);

        jdbc.execute("CREATE TABLE users(id BIGINT PRIMARY KEY, school_id BIGINT, status INT)");
        jdbc.execute("CREATE TABLE teaching_courses(id VARCHAR(36) PRIMARY KEY, school_id BIGINT, name VARCHAR(120), room VARCHAR(120))");
        jdbc.execute("CREATE TABLE teaching_lessons(id VARCHAR(36) PRIMARY KEY, school_id BIGINT, course_id VARCHAR(36), starts_at TIMESTAMP, ends_at TIMESTAMP, cancelled BOOLEAN)");
        jdbc.execute("CREATE TABLE student_course_schedules(user_id BIGINT PRIMARY KEY, first_monday DATE, courses_json TEXT)");
        jdbc.execute("CREATE TABLE school_empty_room_snapshots(school_id BIGINT NOT NULL, target_date DATE NOT NULL, snapshot_json TEXT NOT NULL, synced_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL, PRIMARY KEY(school_id, target_date))");

        jdbc.update("INSERT INTO users VALUES(10, 1, 1)");
        jdbc.update("INSERT INTO teaching_courses VALUES('c1', 1, '高等数学', 'D-204(本校区)')");
        jdbc.update("INSERT INTO teaching_courses VALUES('c2', 1, '大学英语', 'D-315(本校区)')");
        jdbc.update("INSERT INTO teaching_courses VALUES('c3', 1, '计算机组成', 'F2-418(本校区)')");
        // Occupy D-204 during 2026-12-09 08:30-10:05 (periods 1-2)
        Instant s = LocalDate.of(2026, 12, 9).atTime(8, 30).atZone(EmptyClassroomService.SCHOOL_ZONE).toInstant();
        Instant e = LocalDate.of(2026, 12, 9).atTime(10, 5).atZone(EmptyClassroomService.SCHOOL_ZONE).toInstant();
        jdbc.update("INSERT INTO teaching_lessons VALUES('l1', 1, 'c1', ?, ?, FALSE)", Timestamp.from(s), Timestamp.from(e));

        User u = new User();
        u.setId(10L);
        u.setSchoolId(1L);
        u.setStatus(1);
        when(users.findById(10L)).thenReturn(u);

        Clock fixed = Clock.fixed(LocalDate.of(2026, 12, 9).atTime(9, 0).atZone(EmptyClassroomService.SCHOOL_ZONE).toInstant(), EmptyClassroomService.SCHOOL_ZONE);
        service = new EmptyClassroomService(jdbc, json, client, users, 1L, fixed);
    }

    @Test
    void queriesFreeAndOccupiedRoomsFromLocalSchedulesAndFiltersByBuilding() {
        var res = service.query(10L, LocalDate.of(2026, 12, 9), 1, 2, null);
        assertEquals("CAMPUS_SCHEDULE", res.dataSource());
        assertEquals(2, res.freeRooms().size());
        assertEquals(1, res.occupiedRooms().size());
        assertEquals("D-204", res.occupiedRooms().get(0).room());
        assertTrue(res.freeRooms().stream().anyMatch(r -> r.room().equals("D-315") && r.building().equals("D座")));
        assertTrue(res.freeRooms().stream().anyMatch(r -> r.room().equals("F2-418") && r.building().equals("F2楼")));

        var onlyD = service.query(10L, LocalDate.of(2026, 12, 9), 1, 2, "D座");
        assertEquals(1, onlyD.freeRooms().size());
        assertEquals("D-315", onlyD.freeRooms().get(0).room());
    }

    @Test
    void parsesZdjwLiveOccupancyAndSwitchesSourceToZdjwLive() throws Exception {
        when(client.login("20250001", "pw")).thenReturn(json.readTree("""
                {"token":"tok","secret":"sec","user_info":{"biz_type_infos":[{"id":1}]}}
                """));
        when(client.call(eq("/room/borrow/campus/building/search"), anyMap(), eq("sec"), eq("tok"))).thenReturn(json.readTree("""
                [{"id":"b1","name":"D座","campus_id":"c1"}]
                """));
        when(client.call(eq("/room/borrow/occupancy/search"), anyMap(), eq("sec"), eq("tok"))).thenReturn(json.readTree("""
                [
                  {"room_name":"D-101","building_name":"D座","seats":60,"occupied_units":[1,2]},
                  {"room_name":"D-102","building_name":"D座","seats":45,"occupied_units":[5,6]}
                ]
                """));

        var res = service.syncFromAcademicPortal(10L, "20250001", "pw", LocalDate.of(2026, 12, 9), 1, 2, "D座", () -> true);
        assertEquals("ZDJW_LIVE", res.dataSource());
        assertTrue(res.freeRooms().stream().anyMatch(r -> r.room().equals("D-102") && Integer.valueOf(45).equals(r.seats())));
        assertTrue(res.occupiedRooms().stream().anyMatch(r -> r.room().equals("D-101")));
    }
}
