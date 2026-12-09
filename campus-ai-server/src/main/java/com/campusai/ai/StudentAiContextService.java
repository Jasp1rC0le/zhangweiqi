package com.campusai.ai;

import com.campusai.message.entity.AiMessage;
import com.campusai.timetable.CourseScheduleService;
import com.campusai.timetable.EmptyClassroomService;
import com.campusai.timetable.StudentAcademicRecordsService;
import com.campusai.timetable.UnifiedTimetableService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Builds an owner-scoped, read-only factual context block for the AI chat assistant covering:
 * empty classrooms (with multi-slot fallback & schedule cross-linking), synced exams, official grades/GPA
 * (latest-first with detail breakdowns), extended zdjw records, unified weekly timetable & lesson changes,
 * per-course attendance, day-leave & night-roll-call status, campus jobs, student projects, and canteens.
 */
@Service
public class StudentAiContextService {
    private static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Shanghai");

    private static final Pattern EMPTY_ROOM_HINT = Pattern.compile(
            "空教室|空闲教室|没课的教室|自习室|去哪自习|去哪学习|哪[里儿间个]?(?:有|能)?(?:空|自习)|教室空|空着的教室|教学楼.*空");
    private static final Pattern EXAM_HINT = Pattern.compile(
            "考试|考场|期末|期中|补考|缓考|几号考|哪天考|什么时候考|考几门|考试安排|复习计划|备考");
    private static final Pattern GRADE_HINT = Pattern.compile(
            "成绩|绩点|GPA|gpa|分数|挂科|不及格|及格|学分|多少分|考了多少|均分|排名|提分|重修");
    private static final Pattern EXTRA_HINT = Pattern.compile(
            "四六级|CET|cet|校外|等级考|预警|教材|课本|书单|培养方案|毕业学分|未排课|实践课|学籍|专业|班级|学号|个人信息|档案");
    private static final Pattern SCHEDULE_HINT = Pattern.compile(
            "课表|上课|有[啥什么哪]?课|下节课|今天课|明天课|后天课|这周课|本周课|下周课|调课|停课|日程|今天.*安排|明天.*安排|这周.*安排");
    private static final Pattern ATTENDANCE_HINT = Pattern.compile(
            "考勤|出勤|旷课|迟到|早退|请假|销假|缺勤|点名|晚点名|归寝|查寝|签到");
    private static final Pattern CAREER_HINT = Pattern.compile(
            "实习|求职|招聘|岗位|校招|企业|就业|简历|面试|职业规划|找工作|内推|宣讲|项目经历|作品集|竞赛|我的项目");
    private static final Pattern CANTEEN_HINT = Pattern.compile(
            "食堂|吃饭|吃啥|吃什么|餐馆|窗口|美食|午饭|晚饭|早饭|夜宵|外卖");
    private static final Pattern BROAD_PERSONAL_HINT = Pattern.compile(
            "(?:我|本人|咱)(?:这学期|本学期|目前|现在|最近|今天|明天|这周|本周|所有|全部)?(?:的)?(?:情况|信息|学业|安排|汇总|总结|概况|状态|规划|建议|计划|日程|待办)"
                    + "|(?:帮我|给我)(?:规划|安排|总结|分析|看看|梳理).{0,16}(?:今天|明天|这周|本周|学期|学习|自习|复习|考勤|学业|生活)");
    private static final Pattern PERSONAL_REFERENCE = Pattern.compile(
            "我(?:的|这学期|本学期|上学期|今天|明天|后天|这周|本周|下周|目前|现在|已经|有没有|考|挂|修|选|请|缺|迟到|旷)|本人|帮我|给我|查一下我|看看我|我还有|我还差|我有几");
    private static final Pattern PERSONAL_DIRECT_FACT = Pattern.compile(
            "查成绩|查绩点|查课表|查考勤|查考试|查考场|考几门|什么时候考|哪天考|几号考|考了多少|挂了几门|今天有课|明天有课|后天有课|下节课|这周课表|本周课表|下周课表|晚点名签了吗|请假批了吗|学业预警|教材清单|培养方案|未排课");
    private static final Pattern FOLLOW_UP_HINT = Pattern.compile(
            "^(?:那|还有|顺便|再|另外|接着|如果|换成|改查)?(?:今天|明天|后天|大后天|上午|下午|晚上|晚自习|本周|下周|这学期|上学期|还有吗|呢|怎么样|怎么安排|推荐一下|帮我选|离我近|附近).{0,18}$");

    private static final Pattern PERIOD_RANGE = Pattern.compile("第?\\s*([1-9]|1[0-2])\\s*[-—~到至]\\s*([1-9]|1[0-2])\\s*节");
    private static final Pattern SINGLE_PERIOD = Pattern.compile("第\\s*([1-9]|1[0-2])\\s*节");
    private static final Pattern ISO_DATE = Pattern.compile("(20\\d{2})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?");
    private static final Pattern MONTH_DAY = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?");
    private static final Pattern BUILDING_MENTION = Pattern.compile(
            "(?<![A-Za-z0-9])([A-Ha-h]\\d|[A-Ha-h])(?:座|楼|教学楼)?|(主楼|实训楼|实验楼|综合楼|图书馆)");
    private static final String[] WEEKDAY_CN = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final EmptyClassroomService emptyClassrooms;
    private final StudentAcademicRecordsService academicRecords;
    private final CourseScheduleService courseSchedules;
    private final JdbcTemplate jdbc;

    @Autowired(required = false)
    private UnifiedTimetableService unifiedTimetable;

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
        return handlesDirectlyWithLiveContext(question, List.of());
    }

    public boolean handlesDirectlyWithLiveContext(String question, List<AiMessage> history) {
        if (question == null || question.isBlank()) return false;
        String q = question.trim();
        String merged = mergeFollowUpIntent(q, history);

        if (EMPTY_ROOM_HINT.matcher(merged).find() || BROAD_PERSONAL_HINT.matcher(merged).find()) {
            return true;
        }
        if (PERSONAL_DIRECT_FACT.matcher(q).find()) {
            return true;
        }
        boolean hasPersonalRef = PERSONAL_REFERENCE.matcher(q).find()
                || (FOLLOW_UP_HINT.matcher(q).find() && PERSONAL_REFERENCE.matcher(merged).find());
        if (!hasPersonalRef) {
            return false;
        }
        return EXAM_HINT.matcher(merged).find()
                || GRADE_HINT.matcher(merged).find()
                || EXTRA_HINT.matcher(merged).find()
                || SCHEDULE_HINT.matcher(merged).find()
                || ATTENDANCE_HINT.matcher(merged).find()
                || CAREER_HINT.matcher(merged).find()
                || CANTEEN_HINT.matcher(merged).find();
    }

    public String buildContext(Long userId, Long schoolId, String question, ZonedDateTime now) {
        return buildContext(userId, schoolId, question, List.of(), now);
    }

    public String buildContext(Long userId, Long schoolId, String question, List<AiMessage> history, ZonedDateTime now) {
        if (userId == null || schoolId == null) return "";
        String q = question == null ? "" : question.trim();
        if (q.isEmpty()) return "";
        ZonedDateTime current = now == null ? ZonedDateTime.now(CAMPUS_ZONE) : now;
        String intentText = mergeFollowUpIntent(q, history);

        boolean asksRooms = EMPTY_ROOM_HINT.matcher(intentText).find();
        boolean asksExams = EXAM_HINT.matcher(intentText).find();
        boolean asksGrades = GRADE_HINT.matcher(intentText).find();
        boolean asksExtras = EXTRA_HINT.matcher(intentText).find();
        boolean asksSchedule = SCHEDULE_HINT.matcher(intentText).find();
        boolean asksAttendance = ATTENDANCE_HINT.matcher(intentText).find();
        boolean asksCareer = CAREER_HINT.matcher(intentText).find();
        boolean asksCanteen = CANTEEN_HINT.matcher(intentText).find();
        boolean broad = BROAD_PERSONAL_HINT.matcher(intentText).find();

        if (!asksRooms && !asksExams && !asksGrades && !asksExtras && !asksSchedule
                && !asksAttendance && !asksCareer && !asksCanteen && !broad) {
            return "";
        }

        LocalDate targetDate = parseTargetDate(q, current.toLocalDate());
        StringBuilder out = new StringBuilder();
        out.append("\n\n以下是系统为当前登录用户实时读取的本人教务/校园数据（仅限本人权限，绝对真实来源）：\n");
        boolean hasAnySection = false;

        // 1. Empty classrooms (plus auto-inject student's schedule for the same day to enable route-aware advice)
        if (asksRooms && emptyClassrooms != null) {
            appendEmptyRoomSection(out, schoolId, q, current);
            hasAnySection = true;
        }

        // 2. Academic records (exams, grades, extras)
        if ((asksExams || asksGrades || asksExtras || asksCareer || broad) && academicRecords != null) {
            var records = academicRecords.read(userId);
            if (records != null) {
                if (asksExams || broad) {
                    appendExamSection(out, records.exams(), current.toLocalDate());
                    hasAnySection = true;
                }
                if (asksGrades || broad) {
                    appendGradeSection(out, records.grades());
                    hasAnySection = true;
                }
                if (asksExtras || asksExams || asksGrades || asksCareer || broad) {
                    appendExtrasSection(out, records.extras(), asksExtras || broad);
                    hasAnySection = true;
                }
            }
        }

        // 3. Unified or personal timetable (full target week + notices; also co-injected when asking for study rooms)
        if ((asksSchedule || asksRooms || asksExams || broad) && (unifiedTimetable != null || courseSchedules != null)) {
            appendScheduleSection(out, userId, current.toLocalDate(), targetDate);
            hasAnySection = true;
        }

        // 4. Personal attendance breakdown + day leave + night roll call
        if ((asksAttendance || broad) && jdbc != null) {
            appendAttendanceSection(out, userId, schoolId);
            hasAnySection = true;
        }

        // 5. Career jobs & personal projects
        if ((asksCareer || broad) && jdbc != null) {
            if (appendCareerAndProjectSection(out, userId, schoolId, asksCareer)) {
                hasAnySection = true;
            }
        }

        // 6. Campus canteens & merchants
        if (asksCanteen && jdbc != null) {
            if (appendCanteenSection(out, schoolId)) {
                hasAnySection = true;
            }
        }

        if (!hasAnySection) return "";
        out.append("回答规范：上述数据均已获当前用户授权并实时拉取，请直接、自然地用中文结合这些真实事实给出定制化答复")
                .append("（例如具体日期时间、考场、分数、绩点、空教室楼栋与座位、各科考勤与请假状态，或结合用户课表推荐最近空教室/复习计划）；")
                .append("若某项标注为「暂未同步」，直接提醒用户在「课表」或「考勤」页点击「同步教务」即可一键拉取全部数据，绝不编造未提供的记录，也不要推诿称无法查看本人数据。\n");
        return out.toString();
    }

    private String mergeFollowUpIntent(String currentQuestion, List<AiMessage> history) {
        if (history == null || history.isEmpty()) return currentQuestion;
        if (currentQuestion.length() > 28 && !FOLLOW_UP_HINT.matcher(currentQuestion).find()) {
            return currentQuestion;
        }
        StringBuilder merged = new StringBuilder(currentQuestion);
        int added = 0;
        for (int i = history.size() - 1; i >= 0 && added < 2; i--) {
            AiMessage msg = history.get(i);
            if (msg != null && "user".equals(msg.getRole()) && msg.getContent() != null && !msg.getContent().isBlank()) {
                merged.append(' ').append(msg.getContent().trim());
                added++;
            }
        }
        return merged.toString();
    }

    private void appendEmptyRoomSection(StringBuilder out, long schoolId, String q, ZonedDateTime now) {
        LocalDate date = parseTargetDate(q, now.toLocalDate());
        int[] periods = parseTargetPeriods(q, date.equals(now.toLocalDate()) ? now.toLocalTime() : null);
        String building = parseTargetBuilding(q);

        var result = emptyClassrooms.queryForSchool(schoolId, date, periods[0], periods[1], building);
        if (result == null) return;
        out.append("\n【空教室实时查询结果】\n");
        out.append("日期：").append(result.date()).append("（").append(result.weekdayLabel()).append("）")
                .append(" | 时段：").append(result.periodLabel()).append("（").append(result.timeRange()).append("）");
        if (!result.building().isEmpty()) out.append(" | 教学楼筛选：").append(result.building());
        out.append("\n数据来源：").append("ZDJW_LIVE".equals(result.dataSource()) ? "教务系统实时空教室快照" : "校内已同步排课推算")
                .append("（").append(result.note()).append("）\n");

        appendRoomList(out, result);

        // When user asks for a whole half-day (1-4 or 5-8), also probe split 2-period blocks if few whole-half-day rooms are free
        if ((periods[0] == 1 && periods[1] == 4) || (periods[0] == 5 && periods[1] == 8)) {
            int[][] subSlots = periods[0] == 1 ? new int[][]{{1, 2}, {3, 4}} : new int[][]{{5, 6}, {7, 8}};
            for (int[] sub : subSlots) {
                var subResult = emptyClassrooms.queryForSchool(schoolId, date, sub[0], sub[1], building);
                if (subResult != null && !subResult.freeRooms().isEmpty()
                        && subResult.freeRooms().size() > result.freeRooms().size()) {
                    out.append("分段补充（").append(subResult.periodLabel()).append(" ").append(subResult.timeRange())
                            .append("，共 ").append(subResult.freeRooms().size()).append(" 间空闲）：\n");
                    appendRoomListCompact(out, subResult);
                }
            }
        }
    }

    private void appendRoomList(StringBuilder out, EmptyClassroomService.EmptyRoomResult result) {
        if (result.freeRooms().isEmpty()) {
            out.append("当前筛选条件下暂未查到整段空闲教室。\n");
            return;
        }
        out.append("共查到 ").append(result.freeRooms().size()).append(" 间空闲教室（同时段占用 ")
                .append(result.occupiedRooms().size()).append(" 间）：\n");
        appendRoomListCompact(out, result);
    }

    private void appendRoomListCompact(StringBuilder out, EmptyClassroomService.EmptyRoomResult result) {
        Map<String, List<String>> grouped = result.freeRooms().stream()
                .collect(Collectors.groupingBy(
                        EmptyClassroomService.RoomItem::building,
                        LinkedHashMap::new,
                        Collectors.mapping(item -> item.seats() != null && item.seats() > 0
                                ? item.room() + "(" + item.seats() + "座)"
                                : item.room(), Collectors.toList())
                ));
        for (var entry : grouped.entrySet()) {
            out.append("- ").append(entry.getKey()).append("（").append(entry.getValue().size()).append("间）：")
                    .append(String.join("、", entry.getValue().stream().limit(25).toList()));
            if (entry.getValue().size() > 25) out.append(" 等");
            out.append("\n");
        }
    }

    private void appendExamSection(StringBuilder out, StudentAcademicRecordsService.ExamSnapshot exams, LocalDate today) {
        out.append("\n【本人考试安排】\n");
        if (exams == null || exams.syncedAt() == null) {
            out.append("状态：暂未同步教务考试安排。\n");
            return;
        }
        if (exams.items().isEmpty()) {
            out.append("学期：").append(exams.semesterName()).append(" | 当前暂无已公布的考试安排（上次同步：").append(exams.syncedAt()).append("）。\n");
            return;
        }
        var sorted = exams.items().stream()
                .sorted(Comparator.comparing(StudentAcademicRecordsService.ExamItem::finished)
                        .thenComparing(e -> e.date() == null ? "9999-99-99" : e.date())
                        .thenComparing(e -> e.startTime() == null ? "" : e.startTime()))
                .toList();
        out.append("学期：").append(exams.semesterName()).append(" | 共 ").append(sorted.size()).append(" 门：\n");
        for (var e : sorted) {
            out.append("- ").append(e.courseName());
            if (!e.examType().isBlank()) out.append("（").append(e.examType()).append("）");
            out.append("：").append(e.date());
            if (!e.startTime().isBlank()) out.append(" ").append(e.startTime()).append("-").append(e.endTime());
            if (!e.place().isBlank()) out.append(" | 考场：").append(e.place());
            if (e.finished()) {
                out.append(" [已结束]");
            } else {
                String countdown = formatCountdown(e.date(), today);
                out.append(" [待考").append(countdown.isEmpty() ? "" : "，" + countdown).append("]");
            }
            out.append("\n");
        }
    }

    private String formatCountdown(String isoDate, LocalDate today) {
        if (isoDate == null || isoDate.isBlank() || today == null) return "";
        try {
            LocalDate d = LocalDate.parse(isoDate.trim().substring(0, Math.min(10, isoDate.trim().length())));
            long diff = ChronoUnit.DAYS.between(today, d);
            if (diff == 0) return "今天考";
            if (diff == 1) return "明天考";
            if (diff > 1) return "距今 " + diff + " 天";
        } catch (RuntimeException ignored) {}
        return "";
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
        List<StudentAcademicRecordsService.GradeSemester> ordered = new ArrayList<>(grades.semesters());
        ordered.sort((a, b) -> compareSemesterDesc(a.semesterName(), b.semesterName()));

        List<String> failedCourses = new ArrayList<>();
        int listed = 0;
        for (var sem : ordered) {
            out.append("学期：").append(sem.semesterName());
            List<String> semMeta = new ArrayList<>();
            if (sem.semesterGp() != null && !sem.semesterGp().isBlank()) semMeta.add("学期绩点 " + sem.semesterGp());
            if (sem.semesterCredits() != null && !sem.semesterCredits().isBlank()) semMeta.add("本学期学分 " + sem.semesterCredits());
            if (!semMeta.isEmpty()) out.append("（").append(String.join("，", semMeta)).append("）");
            out.append("\n");
            for (var c : sem.courses()) {
                if (!c.passed()) {
                    failedCourses.add(c.courseName() + "(" + sem.semesterName() + "：" + c.scoreText() + ")");
                }
                if (listed >= 80) continue;
                out.append("  · ").append(c.courseName())
                        .append("：成绩 ").append(c.scoreText().isBlank() ? "-" : c.scoreText())
                        .append("，学分 ").append(c.credits().isBlank() ? "-" : c.credits())
                        .append("，绩点 ").append(c.gp().isBlank() ? "-" : c.gp());
                if (c.details() != null && !c.details().isEmpty()) {
                    String detailText = c.details().stream()
                            .filter(d -> d != null && !d.type().isBlank() && !d.scoreText().isBlank())
                            .map(d -> d.type() + ":" + d.scoreText())
                            .collect(Collectors.joining("/"));
                    if (!detailText.isBlank()) out.append("（").append(detailText).append("）");
                }
                if (!c.passed()) out.append(" [未通过]");
                out.append("\n");
                listed++;
            }
        }
        if (!failedCourses.isEmpty()) {
            out.append("未通过课程汇总（").append(failedCourses.size()).append("门）：")
                    .append(String.join("、", failedCourses)).append("\n");
        }
    }

    private static int compareSemesterDesc(String a, String b) {
        String sa = a == null ? "" : a;
        String sb = b == null ? "" : b;
        return sb.compareTo(sa);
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
            if (p.educationLevel() != null && !p.educationLevel().isBlank()) out.append(" | 层次：").append(p.educationLevel());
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

    private void appendScheduleSection(StringBuilder out, long userId, LocalDate today, LocalDate targetDate) {
        LocalDate focusDate = targetDate == null ? today : targetDate;
        LocalDate monday = focusDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        if (unifiedTimetable != null) {
            try {
                var week = unifiedTimetable.week(userId, "STUDENT", monday, null);
                if (week != null) {
                    out.append("\n【本人合并课表（含教学排课与调停课）】\n");
                    out.append("覆盖周次：").append(week.monday()).append(" 至 ").append(week.sunday());
                    if (week.next() != null) {
                        out.append(" | ").append(week.focusLabel()).append("：").append(week.next().date())
                                .append(" ").append(week.next().timeLabel()).append(" ").append(week.next().name());
                        if (week.next().room() != null && !week.next().room().isBlank()) {
                            out.append(" @ ").append(week.next().room());
                        }
                    }
                    out.append("\n");
                    Map<LocalDate, List<UnifiedTimetableService.Entry>> byDay = new LinkedHashMap<>();
                    for (int i = 0; i < 7; i++) byDay.put(monday.plusDays(i), new ArrayList<>());
                    for (var entry : week.entries()) {
                        byDay.computeIfAbsent(entry.date(), k -> new ArrayList<>()).add(entry);
                    }
                    for (var dayEntry : byDay.entrySet()) {
                        LocalDate d = dayEntry.getKey();
                        List<UnifiedTimetableService.Entry> list = dayEntry.getValue();
                        String tag = d.equals(today) ? "（今天）" : d.equals(today.plusDays(1)) ? "（明天）" : "";
                        out.append(d).append(" ").append(WEEKDAY_CN[d.getDayOfWeek().getValue()]).append(tag).append("：");
                        if (list.isEmpty()) {
                            out.append("无课\n");
                            continue;
                        }
                        out.append("\n");
                        for (var e : list) {
                            out.append("  · ");
                            if (e.startPeriod() != null && e.endPeriod() != null) {
                                out.append("第").append(e.startPeriod()).append("-").append(e.endPeriod()).append("节 ");
                            }
                            if (e.timeLabel() != null && !e.timeLabel().isBlank()) {
                                out.append("(").append(e.timeLabel()).append(") ");
                            }
                            out.append(e.name());
                            if (e.room() != null && !e.room().isBlank()) out.append(" @ ").append(e.room());
                            if (e.teacher() != null && !e.teacher().isBlank()) out.append("（").append(e.teacher()).append("）");
                            if (e.cancelled()) out.append(" [已停课]");
                            if (e.attendance() != null && !e.attendance().isBlank() && !"UNKNOWN".equals(e.attendance())) {
                                out.append(" [考勤:").append(translateAttendance(e.attendance())).append("]");
                            }
                            out.append("\n");
                        }
                    }
                    if (week.notices() != null && !week.notices().isEmpty()) {
                        out.append("近期调停课提醒：\n");
                        for (var n : week.notices().stream().limit(5).toList()) {
                            out.append("  · ").append(n.course() == null ? "课程通知" : n.course());
                            if (n.kind() != null && !n.kind().isBlank()) out.append("（").append(n.kind()).append("）");
                            if (n.room() != null && !n.room().isBlank()) out.append(" @ ").append(n.room());
                            if (n.startsAt() != null) {
                                out.append(" ").append(n.startsAt().atZone(CAMPUS_ZONE).toLocalDateTime());
                            }
                            out.append("\n");
                        }
                    }
                    return;
                }
            } catch (RuntimeException ignored) {
                // Fall back to personal CourseScheduleService below
            }
        }

        if (courseSchedules == null) return;
        try {
            var state = courseSchedules.get(userId);
            out.append("\n【本人课表】\n");
            if (state == null || state.schedule() == null) {
                out.append("状态：暂未同步个人课表。\n");
                return;
            }
            var snap = state.schedule();
            LocalDate firstMonday = snap.firstMonday();
            long days = ChronoUnit.DAYS.between(firstMonday, focusDate);
            int currentWeek = days >= 0 ? (int) (days / 7) + 1 : 0;
            out.append("学期：").append(snap.semester()).append(" | 查询周次：第 ").append(currentWeek).append(" 周（")
                    .append(monday).append(" 至 ").append(monday.plusDays(6)).append("）\n");
            for (int i = 0; i < 7; i++) {
                LocalDate d = monday.plusDays(i);
                String tag = d.equals(today) ? "今日" : d.equals(today.plusDays(1)) ? "明日" : WEEKDAY_CN[d.getDayOfWeek().getValue()];
                appendDayCourses(out, tag + "（" + d + " " + WEEKDAY_CN[d.getDayOfWeek().getValue()] + "）", snap, firstMonday, d);
            }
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

            // Per-course attendance breakdown (crucial for 1/3 absence threshold checks)
            try {
                var byCourse = jdbc.queryForList("""
                        SELECT c.name AS course_name,
                               COUNT(*) AS total_cnt,
                               SUM(CASE WHEN a.status = 'ABSENT' THEN 1 ELSE 0 END) AS absent_cnt,
                               SUM(CASE WHEN a.status = 'LATE' THEN 1 ELSE 0 END) AS late_cnt,
                               SUM(CASE WHEN a.status = 'EXCUSED' THEN 1 ELSE 0 END) AS excused_cnt
                        FROM teaching_attendance a
                        JOIN teaching_lessons l ON l.id = a.lesson_id AND l.school_id = ?
                        JOIN teaching_courses c ON c.id = l.course_id AND c.school_id = l.school_id
                        WHERE a.student_id = ? AND l.cancelled = FALSE AND a.status <> 'UNKNOWN'
                        GROUP BY c.id, c.name
                        ORDER BY absent_cnt DESC, late_cnt DESC, total_cnt DESC
                        LIMIT 15
                        """, schoolId, studentId);
                if (!byCourse.isEmpty()) {
                    out.append("分课程考勤明细：\n");
                    for (var c : byCourse) {
                        int total = ((Number) c.get("total_cnt")).intValue();
                        int ab = ((Number) c.get("absent_cnt")).intValue();
                        int lt = ((Number) c.get("late_cnt")).intValue();
                        int ex = ((Number) c.get("excused_cnt")).intValue();
                        out.append("  · ").append(c.get("course_name"))
                                .append("：已记 ").append(total).append(" 次（旷课 ").append(ab)
                                .append("，迟到 ").append(lt).append("，请假 ").append(ex).append("）\n");
                    }
                }
            } catch (DataAccessException ignored) {}

            // Day leave applications
            try {
                var leaves = jdbc.queryForList("""
                        SELECT from_date, to_date, days, leave_type, status, request_kind, reason
                        FROM teaching_day_leave_applications
                        WHERE school_id = ? AND student_id = ?
                        ORDER BY created_at DESC
                        LIMIT 5
                        """, schoolId, studentId);
                if (!leaves.isEmpty()) {
                    out.append("近期按天请假/销假记录：\n");
                    for (var lv : leaves) {
                        out.append("  · ").append(lv.get("from_date")).append(" 至 ").append(lv.get("to_date"))
                                .append("（").append(lv.get("days")).append("天，")
                                .append(Objects.toString(lv.get("leave_type"), "请假")).append("）")
                                .append(" 状态：").append(translateLeaveStatus(Objects.toString(lv.get("status"), "")))
                                .append("\n");
                    }
                }
            } catch (DataAccessException ignored) {}

            // Night roll call recent status
            try {
                var nights = jdbc.queryForList("""
                        SELECT r.night_date, m.checked_at, m.follow_up, m.excused_snapshot
                        FROM teaching_night_roll_call_members m
                        JOIN teaching_night_roll_call_rounds r ON r.id = m.round_id AND r.school_id = ?
                        WHERE m.student_id = ?
                        ORDER BY r.night_date DESC
                        LIMIT 5
                        """, schoolId, studentId);
                if (!nights.isEmpty()) {
                    out.append("近期晚点名记录：\n");
                    for (var nr : nights) {
                        String st = nr.get("checked_at") != null ? "已签到"
                                : Boolean.TRUE.equals(nr.get("excused_snapshot")) || Integer.valueOf(1).equals(nr.get("excused_snapshot")) ? "已请假免签"
                                : nr.get("follow_up") != null ? "跟进(" + nr.get("follow_up") + ")"
                                : "未签到";
                        out.append("  · ").append(nr.get("night_date")).append("：").append(st).append("\n");
                    }
                }
            } catch (DataAccessException ignored) {}
        } catch (DataAccessException ignored) {
        }
    }

    private boolean appendCareerAndProjectSection(StringBuilder out, long userId, long schoolId, boolean explicitCareer) {
        boolean wrote = false;
        try {
            var projects = jdbc.queryForList("""
                    SELECT title, track, updated_at
                    FROM student_projects
                    WHERE user_id = ? AND archived = FALSE
                    ORDER BY updated_at DESC
                    LIMIT 8
                    """, userId);
            if (!projects.isEmpty()) {
                out.append("\n【本人已记录的项目/作品集】\n");
                for (var p : projects) {
                    out.append("- ").append(p.get("title"));
                    if (p.get("track") != null) out.append("（赛道：").append(p.get("track")).append("）");
                    out.append("\n");
                }
                wrote = true;
            }
        } catch (DataAccessException ignored) {}

        if (explicitCareer) {
            try {
                var jobs = jdbc.queryForList("""
                        SELECT j.title, j.employment_type, j.location, e.name AS employer_name, e.industry
                        FROM campus_jobs j
                        JOIN campus_employers e ON e.id = j.employer_id AND e.school_id = j.school_id
                        WHERE j.school_id = ? AND j.status = 'PUBLISHED' AND e.status = 'PUBLISHED'
                          AND (j.expires_at IS NULL OR j.expires_at >= NOW())
                        ORDER BY COALESCE(j.posted_at, j.created_at) DESC
                        LIMIT 12
                        """, schoolId);
                if (!jobs.isEmpty()) {
                    out.append("\n【本校在招校企/实习岗位】\n");
                    for (var j : jobs) {
                        out.append("- ").append(j.get("employer_name")).append(" · ").append(j.get("title"));
                        if (j.get("employment_type") != null) out.append("（").append(j.get("employment_type")).append("）");
                        if (j.get("location") != null) out.append(" | 地点：").append(j.get("location"));
                        out.append("\n");
                    }
                    wrote = true;
                }
            } catch (DataAccessException ignored) {}
        }
        return wrote;
    }

    private boolean appendCanteenSection(StringBuilder out, long schoolId) {
        try {
            var rows = jdbc.queryForList("""
                    SELECT c.name AS canteen_name, m.name AS merchant_name, m.location, m.operating_status,
                           m.description, ROUND(AVG(r.score), 1) AS avg_score, COUNT(r.id) AS rating_cnt
                    FROM campus_canteen_merchants m
                    JOIN campus_canteens c ON c.id = m.canteen_id AND c.school_id = m.school_id
                    LEFT JOIN campus_merchant_ratings r ON r.merchant_id = m.id AND r.school_id = m.school_id
                    WHERE m.school_id = ? AND m.status = 'PUBLISHED' AND c.status = 'PUBLISHED'
                    GROUP BY m.id, c.name, m.name, m.location, m.operating_status, m.description
                    ORDER BY avg_score DESC, rating_cnt DESC, c.name ASC
                    LIMIT 20
                    """, schoolId);
            if (rows.isEmpty()) return false;
            out.append("\n【本校已收录食堂与窗口】\n");
            for (var r : rows) {
                out.append("- ").append(r.get("canteen_name")).append(" · ").append(r.get("merchant_name"));
                if (r.get("location") != null && !r.get("location").toString().isBlank()) {
                    out.append("（").append(r.get("location")).append("）");
                }
                if (r.get("avg_score") != null) {
                    out.append(" 评分 ").append(r.get("avg_score")).append("/5（").append(r.get("rating_cnt")).append("评）");
                }
                if (r.get("description") != null && !r.get("description").toString().isBlank()) {
                    out.append("：").append(r.get("description"));
                }
                out.append("\n");
            }
            return true;
        } catch (DataAccessException ignored) {
            return false;
        }
    }

    private static String translateAttendance(String status) {
        return switch (status) {
            case "ON_TIME" -> "按时";
            case "LATE" -> "迟到";
            case "ABSENT" -> "旷课";
            case "EARLY_LEAVE" -> "早退";
            case "EXCUSED" -> "请假";
            default -> status;
        };
    }

    private static String translateLeaveStatus(String status) {
        return switch (status) {
            case "PENDING" -> "待审批";
            case "APPROVED" -> "已批准";
            case "REJECTED" -> "已驳回";
            case "CANCELLED" -> "已取消/销假";
            default -> status;
        };
    }

    static LocalDate parseTargetDate(String q, LocalDate today) {
        Matcher iso = ISO_DATE.matcher(q);
        if (iso.find()) {
            try {
                return LocalDate.of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)));
            } catch (DateTimeException ignored) {}
        }
        Matcher md = MONTH_DAY.matcher(q);
        if (md.find()) {
            try {
                int month = Integer.parseInt(md.group(1));
                int day = Integer.parseInt(md.group(2));
                LocalDate candidate = LocalDate.of(today.getYear(), month, day);
                if (candidate.isBefore(today.minusMonths(6))) candidate = candidate.plusYears(1);
                return candidate;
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
        if (q.contains("下周")) return today.plusWeeks(1);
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
            if (m.group(2) != null) return m.group(2);
            String p = m.group(1).toUpperCase(Locale.ROOT);
            return p.length() == 1 ? p + "座" : p + "楼";
        }
        return "";
    }
}
