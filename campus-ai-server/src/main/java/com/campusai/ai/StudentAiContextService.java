package com.campusai.ai;

import com.campusai.timetable.CourseScheduleService;
import com.campusai.timetable.EmptyClassroomService;
import com.campusai.timetable.StudentAcademicRecordsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Builds an owner-scoped, read-only factual context block for the AI chat assistant covering:
 * empty classrooms, synced exams, official grades/GPA, extended zdjw records (other exams, warnings,
 * textbooks, unscheduled courses, study plan, profile), personal timetable, and personal attendance.
 */
@Service
public class StudentAiContextService {
    private static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern EMPTY_ROOM_HINT = Pattern.compile(
            "空教室|空闲教室|没课的教室|自习室|去哪自习|哪[里儿间个]?(?:有|能)?(?:空|自习)|教室空|空着的教室|教学楼.*空");
    private static final Pattern EXAM_HINT = Pattern.compile("考试|考场|期末|期中|补考|缓考|几号考|哪天考|什么时候考|考几门|考试安排");
    private static final Pattern GRADE_HINT = Pattern.compile("成绩|绩点|GPA|gpa|分数|挂科|不及格|及格|学分|多少分|考了多少");
    private static final Pattern EXTRA_HINT = Pattern.compile(
            "四六级|CET|cet|校外|等级考|报名|预警|教材|课本|书单|培养方案|毕业学分|未排课|实践课|实习|学籍|专业|班级|学号|个人信息|档案");
    private static final Pattern SCHEDULE_HINT = Pattern.compile("课表|上课|有[啥什么哪]?课|下节课|今天课|明天课|这周课|本周课|安排");
    private static final Pattern ATTENDANCE_HINT = Pattern.compile("考勤|出勤|旷课|迟到|早退|请假|缺勤|点名");
    private static final Pattern BROAD_PERSONAL_HINT = Pattern.compile(
            "(?:我|本人)(?:这学期|本学期|目前|现在|所有|全部)?(?:的)?(?:情况|信息|学业|安排|汇总|总结|概况|状态)");
    private static final Pattern PERIOD_RANGE = Pattern.compile("第?\\s*([1-9]|1[0-2])\\s*[-—~到至]\\s*([1-9]|1[0-2])\\s*节");
    private static final Pattern SINGLE_PERIOD = Pattern.compile("第\\s*([1-9]|1[0-2])\\s*节");
    private static final Pattern ISO_DATE = Pattern.compile("(20\\d{2})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?");
    private static final Pattern BUILDING_MENTION = Pattern.compile("(?<![A-Za-z0-9])(E5|E6|F1|F2|D|G)(?:座|楼|教学楼)?", Pattern.CASE_INSENSITIVE);
    private static final String[] WEEKDAY_CN = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final EmptyClassroomService emptyClassrooms;
    private final StudentAcademicRecordsService academicRecords;
    private final CourseScheduleService courseSchedules;
    private final JdbcTemplate jdbc;

    @Autowired
    public StudentAiContextService(
            EmptyClassroomService emptyClassrooms,
            StudentAcademicRecordsService academicRecords,
            CourseScheduleService courseSchedules,
            JdbcTemplate jdbc
    ) {
        this.emptyClassrooms = emptyClassrooms;
        this.academicRecords = academicRecords;
        this.courseSchedules = courseSchedules;
        this.jdbc = jdbc;
    }

    public boolean handlesDirectlyWithLiveContext(String question) {
        if (question == null || question.isBlank()) return false;
        return EMPTY_ROOM_HINT.matcher(question).find()
                || EXAM_HINT.matcher(question).find()
                || GRADE_HINT.matcher(question).find()
                || EXTRA_HINT.matcher(question).find()
                || BROAD_PERSONAL_HINT.matcher(question).find();
    }

    public String buildContext(Long userId, Long schoolId, String question, ZonedDateTime now) {
        if (userId == null || schoolId == null) return "";
        String q = question == null ? "" : question.trim();
        ZonedDateTime current = now == null ? ZonedDateTime.now(CAMPUS_ZONE) : now;

        boolean asksRooms = EMPTY_ROOM_HINT.matcher(q).find();
        boolean asksExams = EXAM_HINT.matcher(q).find();
        boolean asksGrades = GRADE_HINT.matcher(q).find();
        boolean asksExtras = EXTRA_HINT.matcher(q).find();
        boolean asksSchedule = SCHEDULE_HINT.matcher(q).find();
        boolean asksAttendance = ATTENDANCE_HINT.matcher(q).find();
        boolean broad = BROAD_PERSONAL_HINT.matcher(q).find();

        if (!asksRooms && !asksExams && !asksGrades && !asksExtras && !asksSchedule && !asksAttendance && !broad) {
            return "";
        }

        StringBuilder out = new StringBuilder();
        out.append("\n\n以下是系统为当前登录用户实时读取的本人教务/校园数据（仅限本人权限，绝对真实来源）：\n");
        boolean hasAnySection = false;

        // 1. Empty classrooms
        if (asksRooms && emptyClassrooms != null) {
            appendEmptyRoomSection(out, schoolId, q, current);
            hasAnySection = true;
        }

        // 2. Academic records (exams, grades, extras)
        if ((asksExams || asksGrades || asksExtras || broad) && academicRecords != null) {
            var records = academicRecords.read(userId);
            if (asksExams || broad) {
                appendExamSection(out, records.exams());
                hasAnySection = true;
            }
            if (asksGrades || broad) {
                appendGradeSection(out, records.grades());
                hasAnySection = true;
            }
            if (asksExtras || asksExams || asksGrades || broad) {
                appendExtrasSection(out, records.extras(), asksExtras || broad);
                hasAnySection = true;
            }
        }

        // 3. Personal timetable
        if ((asksSchedule || broad) && courseSchedules != null) {
            appendScheduleSection(out, userId, current.toLocalDate());
            hasAnySection = true;
        }

        // 4. Personal attendance summary
        if ((asksAttendance || broad) && jdbc != null) {
            appendAttendanceSection(out, userId, schoolId);
            hasAnySection = true;
        }

        if (!hasAnySection) return "";
        out.append("回答规范：请直接、自然地用中文回答上述数据中的事实（具体日期、时间、教室、分数、学分或空教室名单）；")
                .append("若某项标注为「暂未同步」，直接提醒用户在「课表」或「考勤」页点击「同步教务」即可读取，绝不编造未提供的记录。\n");
        return out.toString();
    }

    private void appendEmptyRoomSection(StringBuilder out, long schoolId, String q, ZonedDateTime now) {
        LocalDate date = parseTargetDate(q, now.toLocalDate());
        int[] periods = parseTargetPeriods(q, date.equals(now.toLocalDate()) ? now.toLocalTime() : null);
        String building = parseTargetBuilding(q);

        var result = emptyClassrooms.queryForSchool(schoolId, date, periods[0], periods[1], building);
        out.append("\n【空教室实时查询结果】\n");
        out.append("日期：").append(result.date()).append("（").append(result.weekdayLabel()).append("）")
                .append(" | 时段：").append(result.periodLabel()).append("（").append(result.timeRange()).append("）");
        if (!result.building().isEmpty()) out.append(" | 教学楼筛选：").append(result.building());
        out.append("\n数据来源：").append("ZDJW_LIVE".equals(result.dataSource()) ? "教务系统实时空教室快照" : "校内已同步排课推算")
                .append("（").append(result.note()).append("）\n");

        if (result.freeRooms().isEmpty()) {
            out.append("当前筛选条件下暂未查到空闲教室。\n");
        } else {
            out.append("共查到 ").append(result.freeRooms().size()).append(" 间空闲教室（同时段占用 ")
                    .append(result.occupiedRooms().size()).append(" 间）：\n");
            Map<String, List<String>> grouped = result.freeRooms().stream()
                    .collect(Collectors.groupingBy(
                            EmptyClassroomService.RoomItem::building,
                            LinkedHashMap::new,
                            Collectors.mapping(EmptyClassroomService.RoomItem::room, Collectors.toList())
                    ));
            for (var entry : grouped.entrySet()) {
                out.append("- ").append(entry.getKey()).append("（").append(entry.getValue().size()).append("间）：")
                        .append(String.join("、", entry.getValue().stream().limit(25).toList()));
                if (entry.getValue().size() > 25) out.append(" 等");
                out.append("\n");
            }
        }
    }

    private void appendExamSection(StringBuilder out, StudentAcademicRecordsService.ExamSnapshot exams) {
        out.append("\n【本人考试安排】\n");
        if (exams == null || exams.syncedAt() == null) {
            out.append("状态：暂未同步教务考试安排。\n");
            return;
        }
        if (exams.items().isEmpty()) {
            out.append("学期：").append(exams.semesterName()).append(" | 当前暂无已公布的考试安排（上次同步：").append(exams.syncedAt()).append("）。\n");
            return;
        }
        out.append("学期：").append(exams.semesterName()).append(" | 共 ").append(exams.items().size()).append(" 门：\n");
        for (var e : exams.items()) {
            out.append("- ").append(e.courseName());
            if (!e.examType().isBlank()) out.append("（").append(e.examType()).append("）");
            out.append("：").append(e.date());
            if (!e.startTime().isBlank()) out.append(" ").append(e.startTime()).append("-").append(e.endTime());
            if (!e.place().isBlank()) out.append(" | 考场：").append(e.place());
            out.append(e.finished() ? " [已结束]" : " [待考]").append("\n");
        }
    }

    private void appendGradeSection(StringBuilder out, StudentAcademicRecordsService.GradeSnapshot grades) {
        out.append("\n【本人官方成绩单与绩点】\n");
        if (grades == null || grades.syncedAt() == null) {
            out.append("状态：暂未同步教务成绩单。\n");
            return;
        }
        out.append("累计平均学分绩点 (GPA)：").append(grades.totalGp() == null ? "未返回" : grades.totalGp())
                .append(" | 已获总学分：").append(grades.totalCredits() == null ? "未返回" : grades.totalCredits())
                .append("\n");
        if (grades.semesters().isEmpty()) {
            out.append("暂无课程成绩明细。\n");
            return;
        }
        int listed = 0;
        for (var sem : grades.semesters()) {
            out.append("学期：").append(sem.semesterName());
            if (sem.semesterGp() != null && !sem.semesterGp().isBlank()) out.append("（学期绩点 ").append(sem.semesterGp()).append("）");
            out.append("\n");
            for (var c : sem.courses()) {
                if (listed >= 80) break;
                out.append("  · ").append(c.courseName())
                        .append("：成绩 ").append(c.scoreText().isBlank() ? "-" : c.scoreText())
                        .append("，学分 ").append(c.credits().isBlank() ? "-" : c.credits())
                        .append("，绩点 ").append(c.gp().isBlank() ? "-" : c.gp())
                        .append(c.passed() ? "" : " [未通过]")
                        .append("\n");
                listed++;
            }
            if (listed >= 80) break;
        }
    }

    private void appendExtrasSection(StringBuilder out, StudentAcademicRecordsService.ExtrasSnapshot extras, boolean includeEmptyNotice) {
        if (extras == null || extras.syncedAt() == null) {
            if (includeEmptyNotice) {
                out.append("\n【教务拓展信息（校外考试/预警/教材/培养方案/未排课）】\n状态：暂未同步（可在考勤或课表页点「同步教务」一键获取）。\n");
            }
            return;
        }
        boolean wrote = false;
        if (extras.profile() != null) {
            var p = extras.profile();
            out.append("\n【本人教务学籍档案】\n")
                    .append("姓名：").append(p.name()).append(" | 学号：").append(p.studentNumber())
                    .append(" | 学院：").append(p.college()).append(" | 专业：").append(p.major())
                    .append(" | 班级：").append(p.className());
            if (!p.gradeYear().isBlank()) out.append(" | 年级：").append(p.gradeYear());
            out.append("\n");
            wrote = true;
        }
        if (!extras.otherExamGrades().isEmpty() || !extras.otherExamSignups().isEmpty()) {
            out.append("\n【校外考试（四六级 / 等级考试）】\n");
            for (var g : extras.otherExamGrades()) {
                out.append("- 成绩：").append(g.examName());
                if (!g.batchName().isBlank()) out.append("（").append(g.batchName()).append("）");
                out.append("：").append(g.scoreText()).append(g.passed() ? " [通过]" : " [未通过]").append("\n");
            }
            for (var s : extras.otherExamSignups()) {
                out.append("- 报名：").append(s.examName());
                if (!s.batchName().isBlank()) out.append("（").append(s.batchName()).append("）");
                out.append("：").append(s.status()).append("\n");
            }
            wrote = true;
        }
        if (includeEmptyNotice || !extras.earlyWarnings().isEmpty()) {
            out.append("\n【学业预警】\n");
            if (extras.earlyWarnings().isEmpty()) {
                out.append("当前无学业预警记录。\n");
            } else {
                for (var w : extras.earlyWarnings()) {
                    out.append("- ").append(w.type());
                    if (!w.level().isBlank()) out.append("[").append(w.level()).append("]");
                    if (!w.semesterName().isBlank()) out.append(" ").append(w.semesterName());
                    if (!w.reason().isBlank()) out.append("：").append(w.reason());
                    out.append("\n");
                }
            }
            wrote = true;
        }
        if (!extras.unscheduledCourses().isEmpty()) {
            out.append("\n【本学期未排时间课程】\n");
            for (var u : extras.unscheduledCourses()) {
                out.append("- ").append(u.courseName());
                if (!u.teacher().isBlank()) out.append("（教师：").append(u.teacher()).append("）");
                if (!u.credits().isBlank()) out.append(" ").append(u.credits()).append("学分");
                if (!u.remark().isBlank()) out.append(" | ").append(u.remark());
                out.append("\n");
            }
            wrote = true;
        }
        if (!extras.textbooks().isEmpty()) {
            out.append("\n【本学期教材清单】\n");
            for (var t : extras.textbooks()) {
                out.append("- ").append(t.title());
                if (!t.courseName().isBlank()) out.append("（课程：").append(t.courseName()).append("）");
                if (!t.publisher().isBlank()) out.append(" | ").append(t.publisher());
                out.append("\n");
            }
            wrote = true;
        }
        if (extras.studyPlan() != null && (extras.studyPlan().totalRequiredCredits() != null || !extras.studyPlan().modules().isEmpty())) {
            var sp = extras.studyPlan();
            out.append("\n【个人培养方案与学分进度】\n");
            if (sp.totalRequiredCredits() != null || sp.totalEarnedCredits() != null) {
                out.append("总要求学分：").append(Objects.toString(sp.totalRequiredCredits(), "-"))
                        .append(" | 已修学分：").append(Objects.toString(sp.totalEarnedCredits(), "-")).append("\n");
            }
            for (var m : sp.modules()) {
                out.append("- ").append(m.name()).append("：要求 ").append(m.requiredCredits())
                        .append(" / 已修 ").append(m.earnedCredits())
                        .append(m.completed() ? " [已完成]" : "").append("\n");
            }
            wrote = true;
        }
        if (!wrote && includeEmptyNotice) {
            out.append("\n【教务拓展信息】\n已同步教务，当前暂无预警、校外考试或教材等额外记录。\n");
        }
    }

    private void appendScheduleSection(StringBuilder out, long userId, LocalDate today) {
        try {
            var state = courseSchedules.get(userId);
            out.append("\n【本人课表】\n");
            if (state == null || state.schedule() == null) {
                out.append("状态：暂未同步个人课表。\n");
                return;
            }
            var snap = state.schedule();
            LocalDate firstMonday = snap.firstMonday();
            long days = ChronoUnit.DAYS.between(firstMonday, today);
            int currentWeek = days >= 0 ? (int) (days / 7) + 1 : 0;
            out.append("学期：").append(snap.semester()).append(" | 当前第 ").append(currentWeek).append(" 周\n");

            LocalDate tomorrow = today.plusDays(1);
            appendDayCourses(out, "今日（" + today + " " + WEEKDAY_CN[today.getDayOfWeek().getValue()] + "）", snap, firstMonday, today);
            appendDayCourses(out, "明日（" + tomorrow + " " + WEEKDAY_CN[tomorrow.getDayOfWeek().getValue()] + "）", snap, firstMonday, tomorrow);
        } catch (RuntimeException ignored) {
        }
    }

    private void appendDayCourses(StringBuilder out, String label, CourseScheduleService.Snapshot snap, LocalDate firstMonday, LocalDate date) {
        long days = ChronoUnit.DAYS.between(firstMonday, date);
        int week = days >= 0 ? (int) (days / 7) + 1 : -1;
        int wd = date.getDayOfWeek().getValue();
        var matched = snap.courses().stream()
                .filter(c -> c.weekday() == wd && c.weeks() != null && c.weeks().contains(week))
                .sorted(Comparator.comparingInt(c -> c.startPeriod() == null ? 99 : c.startPeriod()))
                .toList();
        out.append(label).append("：");
        if (matched.isEmpty()) {
            out.append("无课\n");
            return;
        }
        out.append("\n");
        for (var c : matched) {
            out.append("  · ");
            if (c.startPeriod() != null && c.endPeriod() != null) {
                out.append("第").append(c.startPeriod()).append("-").append(c.endPeriod()).append("节 ");
            } else if (c.startTime() != null) {
                out.append(c.startTime()).append("-").append(c.endTime()).append(" ");
            }
            out.append(c.name());
            if (c.room() != null && !c.room().isBlank()) out.append(" @ ").append(c.room());
            if (c.teacher() != null && !c.teacher().isBlank()) out.append("（").append(c.teacher()).append("）");
            out.append("\n");
        }
    }

    private void appendAttendanceSection(StringBuilder out, long userId, long schoolId) {
        try {
            var students = jdbc.queryForList(
                    "SELECT id, student_number, name FROM teaching_students WHERE school_id = ? AND user_id = ? LIMIT 1",
                    schoolId, userId
            );
            if (students.isEmpty()) return;
            String studentId = Objects.toString(students.get(0).get("id"), "");
            var rows = jdbc.queryForList("""
                    SELECT a.status, COUNT(*) AS cnt
                    FROM teaching_attendance a
                    JOIN teaching_lessons l ON l.id = a.lesson_id AND l.school_id = ?
                    WHERE a.student_id = ? AND l.cancelled = FALSE
                    GROUP BY a.status
                    """, schoolId, studentId);
            Map<String, Integer> counts = new HashMap<>();
            for (var r : rows) {
                counts.put(Objects.toString(r.get("status"), ""), ((Number) r.get("cnt")).intValue());
            }
            int onTime = counts.getOrDefault("ON_TIME", 0);
            int late = counts.getOrDefault("LATE", 0);
            int absent = counts.getOrDefault("ABSENT", 0);
            int early = counts.getOrDefault("EARLY_LEAVE", 0);
            int excused = counts.getOrDefault("EXCUSED", 0);
            out.append("\n【本人考勤汇总】\n")
                    .append("按时 ").append(onTime).append(" 次 · 迟到 ").append(late)
                    .append(" 次 · 旷课 ").append(absent).append(" 次 · 早退 ").append(early)
                    .append(" 次 · 请假 ").append(excused).append(" 次\n");
        } catch (DataAccessException ignored) {
        }
    }

    static LocalDate parseTargetDate(String q, LocalDate today) {
        Matcher iso = ISO_DATE.matcher(q);
        if (iso.find()) {
            try {
                return LocalDate.of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)));
            } catch (DateTimeException ignored) {}
        }
        if (q.contains("大后天")) return today.plusDays(3);
        if (q.contains("后天")) return today.plusDays(2);
        if (q.contains("明天") || q.contains("明日")) return today.plusDays(1);
        if (q.contains("昨天")) return today.minusDays(1);
        for (int wd = 1; wd <= 7; wd++) {
            String cn = WEEKDAY_CN[wd];
            String alt = wd == 7 ? "星期日" : "星期" + cn.substring(1);
            String alt2 = wd == 7 ? "周天" : "礼拜" + cn.substring(1);
            if (q.contains("下" + cn) || q.contains("下" + alt)) {
                int diff = (wd - today.getDayOfWeek().getValue() + 7) % 7;
                return today.plusDays(diff + 7);
            }
            if (q.contains(cn) || q.contains(alt) || q.contains(alt2)) {
                int diff = (wd - today.getDayOfWeek().getValue() + 7) % 7;
                return today.plusDays(diff);
            }
        }
        return today;
    }

    static int[] parseTargetPeriods(String q, LocalTime currentTime) {
        Matcher range = PERIOD_RANGE.matcher(q);
        if (range.find()) {
            int s = Integer.parseInt(range.group(1));
            int e = Integer.parseInt(range.group(2));
            return new int[]{Math.min(s, e), Math.max(s, e)};
        }
        Matcher single = SINGLE_PERIOD.matcher(q);
        if (single.find()) {
            int p = Integer.parseInt(single.group(1));
            return new int[]{p, p};
        }
        if (q.contains("晚") || q.contains("夜")) return new int[]{9, 10};
        if (q.contains("下午")) return new int[]{5, 8};
        if (q.contains("上午") || q.contains("早上") || q.contains("早八")) return new int[]{1, 4};
        if (currentTime != null) {
            var slot = EmptyClassroomService.resolveSlot(null, null, currentTime);
            return new int[]{slot.startPeriod(), slot.endPeriod()};
        }
        return new int[]{1, 2};
    }

    static String parseTargetBuilding(String q) {
        Matcher m = BUILDING_MENTION.matcher(q);
        if (m.find()) {
            String p = m.group(1).toUpperCase(Locale.ROOT);
            return p.length() == 1 ? p + "座" : p + "楼";
        }
        return "";
    }
}
