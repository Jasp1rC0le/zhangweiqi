package com.campusai.ai;

import com.campusai.timetable.CourseScheduleService;
import com.campusai.timetable.EmptyClassroomService;
import com.campusai.timetable.StudentAcademicRecordsService;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StudentAiContextServiceTest {

    @Test
    void injectsEmptyRoomsExamsGradesAndExtrasIntoAiContext() {
        var rooms = mock(EmptyClassroomService.class);
        var records = mock(StudentAcademicRecordsService.class);
        var schedules = mock(CourseScheduleService.class);

        when(rooms.queryForSchool(eq(1L), eq(LocalDate.of(2026, 12, 9)), eq(5), eq(8), eq("D座")))
                .thenReturn(new EmptyClassroomService.EmptyRoomResult(
                        "2026-12-09", "周三", 5, 8, "第 5–8 节", "14:00–17:25", "D座",
                        "ZDJW_LIVE", "2026-12-09T12:00:00Z", "教务实时",
                        List.of(new EmptyClassroomService.BuildingSummary("D座", 2, 3)),
                        List.of(
                                new EmptyClassroomService.RoomItem("D-209", "D座", 60, "空闲"),
                                new EmptyClassroomService.RoomItem("D-315", "D座", 45, "空闲")
                        ),
                        List.of(new EmptyClassroomService.RoomItem("D-204", "D座", 60, "有课"))
                ));

        var exams = new StudentAcademicRecordsService.ExamSnapshot(
                "2026-2027-1",
                List.of(new StudentAcademicRecordsService.ExamItem("计算机原理与组成", "期末考试", "2027-01-06", "09:00", "11:00", "D-315", false)),
                "2026-12-09T10:00:00Z"
        );
        var grades = new StudentAcademicRecordsService.GradeSnapshot(
                "3.85", "42.5",
                List.of(new StudentAcademicRecordsService.GradeSemester(
                        "1", "2025-2026-2", "3.90", "21.0",
                        List.of(new StudentAcademicRecordsService.GradeCourse("c1", "高等数学", "4", "4.0", "92", true, List.of()))
                )),
                "2026-12-09T10:00:00Z"
        );
        var extras = new StudentAcademicRecordsService.ExtrasSnapshot(
                new StudentAcademicRecordsService.ProfileSummary("张炜奇", "20250001", "智能制造学院", "物联网工程", "25物联网2班", "2025", "本科"),
                List.of(new StudentAcademicRecordsService.OtherExamGrade("大学英语四级", "2026年6月", "548", true, "2026-06-14")),
                List.of(),
                List.of(),
                List.of(new StudentAcademicRecordsService.TextbookItem("计算机组成原理", "计算机原理与组成", "唐朔飞", "高教社", "978-7")),
                List.of(new StudentAcademicRecordsService.UnscheduledCourse("金工实习", "王老师", "2", "集中实践")),
                new StudentAcademicRecordsService.StudyPlanSummary("160", "42.5", List.of()),
                "2026-12-09T10:00:00Z"
        );
        when(records.read(10L)).thenReturn(new StudentAcademicRecordsService.RecordsSnapshot(exams, grades, extras));

        var svc = new StudentAiContextService(rooms, records, schedules, null);
        ZonedDateTime now = LocalDate.of(2026, 12, 9).atTime(13, 0).atZone(ZoneId.of("Asia/Shanghai"));

        String roomCtx = svc.buildContext(10L, 1L, "今天下午D座有空教室吗？", now);
        assertTrue(roomCtx.contains("D-209"));
        assertTrue(roomCtx.contains("D-315"));
        assertTrue(roomCtx.contains("教务系统实时空教室快照"));

        String allCtx = svc.buildContext(10L, 1L, "帮我总结一下我这学期的考试、成绩、四六级和教材情况", now);
        assertTrue(allCtx.contains("计算机原理与组成"));
        assertTrue(allCtx.contains("3.85"));
        assertTrue(allCtx.contains("高等数学"));
        assertTrue(allCtx.contains("大学英语四级"));
        assertTrue(allCtx.contains("548"));
        assertTrue(allCtx.contains("当前无学业预警"));
        assertTrue(allCtx.contains("计算机组成原理"));
        assertTrue(allCtx.contains("金工实习"));
        assertTrue(allCtx.contains("160"));
    }

    @Test
    void distinguishesPersonalLivePriorityFromPublicPolicyQuestionsAndHandlesFollowUps() {
        var svc = new StudentAiContextService(null, null, null, null);
        // Personal & empty-room queries bypass static public short-circuits
        assertTrue(svc.handlesDirectlyWithLiveContext("今天下午D座有空教室吗？"));
        assertTrue(svc.handlesDirectlyWithLiveContext("我的期末考试和考场安排是什么？"));
        assertTrue(svc.handlesDirectlyWithLiveContext("查成绩和这学期绩点"));
        assertTrue(svc.handlesDirectlyWithLiveContext("我请假批了吗？顺便看看我的考勤"));
        assertTrue(svc.handlesDirectlyWithLiveContext("帮我规划一下今天的学习和自习"));
        // Pure public policy questions still go through public policy sources
        assertFalse(svc.handlesDirectlyWithLiveContext("本科生一门课旷课超过三分之一会怎样？"));
        assertFalse(svc.handlesDirectlyWithLiveContext("学校规定上课请假要办什么手续？"));

        // Follow-up question inherits prior user intent
        var prevUser = new com.campusai.message.entity.AiMessage();
        prevUser.setRole("user");
        prevUser.setContent("今天D座有空教室吗？");
        assertTrue(svc.handlesDirectlyWithLiveContext("那明天下午呢？", List.of(prevUser)));
        assertEquals("F2楼", StudentAiContextService.parseTargetBuilding("F2楼有没有空教室"));
        assertEquals("实训楼", StudentAiContextService.parseTargetBuilding("实训楼有空教室吗"));
    }
}
