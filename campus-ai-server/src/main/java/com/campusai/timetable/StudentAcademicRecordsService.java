package com.campusai.timetable;

import com.campusai.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;

import static com.campusai.timetable.SchoolAcademicClient.invalid;

/**
 * Authenticated student's own exam schedule and official course grades synced from zdjw.tsguas.edu.cn.
 * Credentials live only in the active request and are never stored or logged.
 */
@Service
public class StudentAcademicRecordsService {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SchoolAcademicClient client;
    private final UserMapper users;
    private final long school;
    private final Set<Long> active = ConcurrentHashMap.newKeySet();
    private final Map<Long, Long> lastAttempt = new ConcurrentHashMap<>();
    private final Semaphore capacity = new Semaphore(4);

    @Autowired
    public StudentAcademicRecordsService(
            JdbcTemplate jdbc,
            ObjectMapper json,
            SchoolAcademicClient client,
            UserMapper users,
            @Value("${app.timetable.bell-school-id:1}") long school
    ) {
        this.jdbc = jdbc;
        this.json = json;
        this.client = client;
        this.users = users;
        this.school = school;
    }

    public record ExamItem(
            String courseName,
            String examType,
            String date,
            String startTime,
            String endTime,
            String place,
            boolean finished
    ) {}

    public record ExamSnapshot(String semesterName, List<ExamItem> items, String syncedAt) {}

    public record GradeDetail(String type, String scoreText, boolean passed) {}

    public record GradeCourse(
            String id,
            String courseName,
            String credits,
            String gp,
            String scoreText,
            boolean passed,
            List<GradeDetail> details
    ) {}

    public record GradeSemester(
            String id,
            String semesterName,
            String semesterGp,
            String semesterCredits,
            List<GradeCourse> courses
    ) {}

    public record GradeSnapshot(String totalGp, String totalCredits, List<GradeSemester> semesters, String syncedAt) {}

    public record RecordsSnapshot(ExamSnapshot exams, GradeSnapshot grades) {}

    public record SyncResult(RecordsSnapshot records, List<String> warnings) {}

    public RecordsSnapshot read(long owner) {
        return new RecordsSnapshot(readExams(owner), readGrades(owner));
    }

    private ExamSnapshot readExams(long owner) {
        try {
            var rows = jdbc.query(
                    "SELECT semester_name, items_json, synced_at FROM student_academic_exams WHERE user_id = ?",
                    (rs, n) -> {
                        String sem = Objects.toString(rs.getString("semester_name"), "");
                        String raw = rs.getString("items_json");
                        Timestamp ts = rs.getTimestamp("synced_at");
                        List<ExamItem> items = parseStored(raw, new TypeReference<List<ExamItem>>() {}, List.of());
                        return new ExamSnapshot(sem, items, ts == null ? null : ts.toInstant().toString());
                    },
                    owner
            );
            return rows.isEmpty() ? new ExamSnapshot("", List.of(), null) : rows.get(0);
        } catch (DataAccessException ignored) {
            return new ExamSnapshot("", List.of(), null);
        }
    }

    private GradeSnapshot readGrades(long owner) {
        try {
            var rows = jdbc.query(
                    "SELECT total_gp, total_credits, semesters_json, synced_at FROM student_academic_grades WHERE user_id = ?",
                    (rs, n) -> {
                        String gp = rs.getString("total_gp");
                        String credits = rs.getString("total_credits");
                        String raw = rs.getString("semesters_json");
                        Timestamp ts = rs.getTimestamp("synced_at");
                        List<GradeSemester> semesters = parseStored(raw, new TypeReference<List<GradeSemester>>() {}, List.of());
                        return new GradeSnapshot(gp, credits, semesters, ts == null ? null : ts.toInstant().toString());
                    },
                    owner
            );
            return rows.isEmpty() ? new GradeSnapshot(null, null, List.of(), null) : rows.get(0);
        } catch (DataAccessException ignored) {
            return new GradeSnapshot(null, null, List.of(), null);
        }
    }

    private <T> T parseStored(String raw, TypeReference<T> type, T fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            T parsed = json.readValue(raw, type);
            return parsed == null ? fallback : parsed;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    public SyncResult sync(long owner, String username, String password, BooleanSupplier session) {
        verify(owner, session);
        if (username == null || username.isBlank() || username.length() > 100 || username.chars().anyMatch(c -> c < 32)
                || password == null || password.isEmpty() || password.length() > 128) {
            throw invalid("请填写教务账号和密码");
        }
        reserve(owner);
        try {
            JsonNode auth = client.login(username.strip(), password);
            String token = SchoolAcademicParser.text(auth, "token");
            String secret = SchoolAcademicParser.text(auth, "secret");
            JsonNode user = auth.get("user_info");
            if (user == null || !user.isObject() || token.isBlank() || secret.isBlank()) {
                throw invalid("教务登录回执不完整");
            }
            JsonNode biz = user.get("biz_type_infos");
            if (biz == null || !biz.isArray() || biz.isEmpty()) {
                throw invalid("此教务账号没有可用的学生业务");
            }
            var programs = new ArrayList<String>();
            for (var item : biz) {
                String id = SchoolAcademicParser.text(item, "id");
                if (!id.isBlank() && id.length() <= 100 && !programs.contains(id)) programs.add(id);
            }
            if (programs.isEmpty()) throw invalid("教务业务编号不完整");
            verify(owner, session);
            return syncFromAuthenticatedSession(owner, token, secret, programs, session);
        } finally {
            release(owner);
        }
    }

    public SyncResult syncFromAuthenticatedSession(
            long owner,
            String token,
            String secret,
            List<String> programs,
            BooleanSupplier session
    ) {
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        var warnings = new ArrayList<String>();
        var semesterNames = new LinkedHashMap<String, String>();
        var programCurrentSemesters = new LinkedHashMap<String, SchoolAcademicParser.Semester>();

        for (String program : programs) {
            if (!session.getAsBoolean()) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录已变化，未保存教务记录");
            }
            try {
                JsonNode semResp = client.call("/common/get-semester",
                        Map.of("token", token, "biz_type_id", program), secret, token);
                collectSemesterNames(semResp, semesterNames);
                var current = SchoolAcademicParser.semester(semResp, today);
                programCurrentSemesters.put(program, current);
            } catch (ResponseStatusException failure) {
                warnings.add("部分学期目录读取失败");
            }
        }

        // 1. Fetch exam schedules for current semester across programs
        var examItems = new ArrayList<ExamItem>();
        var examKeys = new HashSet<String>();
        String primarySemesterLabel = "";
        boolean examFetched = false;
        for (var entry : programCurrentSemesters.entrySet()) {
            String program = entry.getKey();
            var sem = entry.getValue();
            if (primarySemesterLabel.isBlank()) primarySemesterLabel = sem.label();
            try {
                JsonNode rawExams = client.call("/student/exam/schedule/lesson/get-exam-tasks",
                        Map.of("token", token, "biz_type_id", program, "semester_id", sem.id()),
                        secret, token);
                examFetched = true;
                for (ExamItem item : parseExams(rawExams, today)) {
                    String key = item.courseName() + "\0" + item.date() + "\0" + item.startTime() + "\0" + item.place();
                    if (examKeys.add(key)) examItems.add(item);
                }
            } catch (ResponseStatusException failure) {
                warnings.add("本学期考试安排暂时无法读取");
            }
        }
        examItems.sort(Comparator.comparing(ExamItem::date).thenComparing(ExamItem::startTime).thenComparing(ExamItem::courseName));

        // 2. Fetch course grades across programs (kind=all)
        String totalGp = null;
        String totalCredits = null;
        var mergedSemesters = new LinkedHashMap<String, GradeSemester>();
        boolean gradesFetched = false;
        for (String program : programs) {
            try {
                JsonNode rawGrades = client.call("/student/exam/grade/get-grades",
                        Map.of("token", token, "biz_type_id", program, "kind", "all"),
                        secret, token);
                gradesFetched = true;
                var parsed = parseGrades(rawGrades, semesterNames);
                if (totalGp == null && parsed.totalGp() != null && !parsed.totalGp().isBlank()) totalGp = parsed.totalGp();
                if (totalCredits == null && parsed.totalCredits() != null && !parsed.totalCredits().isBlank()) totalCredits = parsed.totalCredits();
                for (var sem : parsed.semesters()) {
                    var existing = mergedSemesters.get(sem.id());
                    if (existing == null) {
                        mergedSemesters.put(sem.id(), sem);
                    } else {
                        var combined = new ArrayList<>(existing.courses());
                        var seen = new HashSet<String>();
                        for (var c : combined) seen.add(c.id() + "\0" + c.courseName());
                        for (var c : sem.courses()) {
                            if (seen.add(c.id() + "\0" + c.courseName())) combined.add(c);
                        }
                        mergedSemesters.put(sem.id(), new GradeSemester(existing.id(), existing.semesterName(),
                                existing.semesterGp(), existing.semesterCredits(), List.copyOf(combined)));
                    }
                }
            } catch (ResponseStatusException failure) {
                warnings.add("教务成绩单暂时无法读取");
            }
        }

        if (!session.getAsBoolean()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录已变化，未保存教务记录");
        }
        if (examFetched) {
            saveExams(owner, primarySemesterLabel, examItems);
        }
        if (gradesFetched) {
            saveGrades(owner, totalGp, totalCredits, List.copyOf(mergedSemesters.values()));
        }
        return new SyncResult(read(owner), List.copyOf(warnings));
    }

    private void saveExams(long owner, String semesterName, List<ExamItem> items) {
        try {
            String payload = json.writeValueAsString(items);
            jdbc.update("""
                    INSERT INTO student_academic_exams (user_id, semester_name, items_json, synced_at, updated_at)
                    VALUES (?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE
                        semester_name = VALUES(semester_name),
                        items_json = VALUES(items_json),
                        synced_at = CURRENT_TIMESTAMP(6),
                        updated_at = CURRENT_TIMESTAMP(6)
                    """, owner, truncate(semesterName, 120), payload);
        } catch (Exception failure) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "保存考试安排失败，请稍后重试");
        }
    }

    private void saveGrades(long owner, String totalGp, String totalCredits, List<GradeSemester> semesters) {
        try {
            String payload = json.writeValueAsString(semesters);
            jdbc.update("""
                    INSERT INTO student_academic_grades (user_id, total_gp, total_credits, semesters_json, synced_at, updated_at)
                    VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE
                        total_gp = VALUES(total_gp),
                        total_credits = VALUES(total_credits),
                        semesters_json = VALUES(semesters_json),
                        synced_at = CURRENT_TIMESTAMP(6),
                        updated_at = CURRENT_TIMESTAMP(6)
                    """, owner, truncate(totalGp, 32), truncate(totalCredits, 32), payload);
        } catch (Exception failure) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "保存成绩单失败，请稍后重试");
        }
    }

    static void collectSemesterNames(JsonNode response, Map<String, String> out) {
        if (response == null) return;
        JsonNode root = SchoolAcademicParser.data(response);
        JsonNode list = root != null && root.isArray() ? root : null;
        if (list == null && root != null) {
            for (String key : List.of("semesters", "semester_list", "semesterList", "list", "rows")) {
                var candidate = root.get(key);
                if (candidate != null && candidate.isArray()) {
                    list = candidate;
                    break;
                }
            }
        }
        if (list == null) return;
        for (var item : list) {
            String id = SchoolAcademicParser.text(item, "id", "semester_id", "semesterId");
            if (id.isBlank()) continue;
            String label = SchoolAcademicParser.text(item, "semester_name", "semester_text", "text", "semester", "name");
            String year = SchoolAcademicParser.text(item, "year", "academic_year", "school_year");
            String term = SchoolAcademicParser.text(item, "term", "term_name", "termName");
            if (!year.isBlank() && !label.contains(year)) {
                String t = term.isBlank() ? label : term;
                label = year + "学年 " + ("1".equals(t) ? "第一学期" : "2".equals(t) ? "第二学期" : t);
            }
            if (label.isBlank()) label = "学期 " + id;
            out.putIfAbsent(id, label);
        }
    }

    static List<ExamItem> parseExams(JsonNode raw, LocalDate today) {
        if (raw == null || raw.isNull()) return List.of();
        JsonNode root = SchoolAcademicParser.data(raw);
        JsonNode list = root != null && root.isArray() ? root : null;
        if (list == null && root != null) {
            for (String key : List.of("exam_tasks", "examTasks", "exams", "list", "rows")) {
                var candidate = root.get(key);
                if (candidate != null && candidate.isArray()) {
                    list = candidate;
                    break;
                }
            }
        }
        if (list == null || list.isEmpty()) return List.of();

        var out = new ArrayList<ExamItem>();
        for (var node : list) {
            if (out.size() >= 100) break;
            String courseName = truncate(SchoolAcademicParser.text(node, "course_name", "courseName", "name"), 120);
            if (courseName.isBlank()) continue;
            String examType = truncate(SchoolAcademicParser.text(node, "exam_type_name", "examTypeName", "exam_type", "examType"), 40);
            String date = normalizeDate(SchoolAcademicParser.text(node, "date", "exam_date", "examDate"));
            String startTime = normalizeClock(SchoolAcademicParser.text(node, "time_start", "start_time", "startTime"));
            String endTime = normalizeClock(SchoolAcademicParser.text(node, "time_end", "end_time", "endTime"));
            String place = truncate(SchoolAcademicParser.text(node, "place_name", "placeName", "room", "exam_room", "place"), 120);
            boolean finished = isTruthy(node.get("finished"));
            if (!finished && !date.isBlank()) {
                try {
                    LocalDate examDay = LocalDate.parse(date);
                    if (examDay.isBefore(today)) finished = true;
                } catch (Exception ignored) {}
            }
            out.add(new ExamItem(courseName, examType, date, startTime, endTime, place, finished));
        }
        return out;
    }

    static GradeSnapshot parseGrades(JsonNode raw, Map<String, String> semesterNames) {
        if (raw == null || raw.isNull()) return new GradeSnapshot(null, null, List.of(), null);
        JsonNode root = SchoolAcademicParser.data(raw);
        if (root == null || !root.isObject()) return new GradeSnapshot(null, null, List.of(), null);

        String totalGp = truncate(SchoolAcademicParser.text(root, "total_gp", "totalGp", "gpa"), 32);
        String totalCredits = truncate(SchoolAcademicParser.text(root, "total_credits", "totalCredits"), 32);
        JsonNode semNodes = root.get("semester_lessons");
        if (semNodes == null || !semNodes.isArray()) semNodes = root.get("semesters");
        if (semNodes == null || !semNodes.isArray()) {
            return new GradeSnapshot(blankToNull(totalGp), blankToNull(totalCredits), List.of(), null);
        }

        var semesters = new ArrayList<GradeSemester>();
        for (var sl : semNodes) {
            if (semesters.size() >= 40) break;
            String semId = truncate(SchoolAcademicParser.text(sl, "id", "semester_id", "semesterId"), 64);
            String semName = SchoolAcademicParser.text(sl, "semester_name", "semesterName", "name");
            if (semName.isBlank()) semName = semesterNames.getOrDefault(semId, semId.isBlank() ? "未命名学期" : "学期 " + semId);
            String semGp = blankToNull(truncate(SchoolAcademicParser.text(sl, "semester_gp", "semesterGp"), 32));
            String semCredits = blankToNull(truncate(SchoolAcademicParser.text(sl, "semester_credits", "semesterCredits"), 32));
            JsonNode lessonNodes = sl.get("lessons");
            var courses = new ArrayList<GradeCourse>();
            if (lessonNodes != null && lessonNodes.isArray()) {
                for (var lesson : lessonNodes) {
                    if (courses.size() >= 120) break;
                    String courseName = truncate(SchoolAcademicParser.text(lesson, "course_name", "courseName", "name"), 120);
                    if (courseName.isBlank()) continue;
                    String lessonId = truncate(SchoolAcademicParser.text(lesson, "id", "lesson_id", "course_code"), 64);
                    String credits = truncate(SchoolAcademicParser.text(lesson, "course_credit", "courseCredit", "credits"), 16);
                    String gp = truncate(SchoolAcademicParser.text(lesson, "course_gp", "courseGp", "gp"), 16);
                    String scoreText = truncate(SchoolAcademicParser.text(lesson, "score_text", "scoreText", "score", "grade"), 32);
                    boolean passed = !isExplicitlyFalse(lesson.get("passed"));
                    var details = new ArrayList<GradeDetail>();
                    JsonNode subNodes = lesson.get("exam_grades");
                    if (subNodes != null && subNodes.isArray()) {
                        for (var sub : subNodes) {
                            if (details.size() >= 12) break;
                            String type = truncate(SchoolAcademicParser.text(sub, "type", "name"), 40);
                            String subScore = truncate(SchoolAcademicParser.text(sub, "score_text", "scoreText", "score"), 32);
                            if (!type.isBlank() || !subScore.isBlank()) {
                                details.add(new GradeDetail(type, subScore, !isExplicitlyFalse(sub.get("passed"))));
                            }
                        }
                    }
                    courses.add(new GradeCourse(lessonId, courseName, credits, gp, scoreText, passed, List.copyOf(details)));
                }
            }
            semesters.add(new GradeSemester(semId, truncate(semName, 120), semGp, semCredits, List.copyOf(courses)));
        }
        return new GradeSnapshot(blankToNull(totalGp), blankToNull(totalCredits), List.copyOf(semesters), null);
    }

    private void verify(long owner, BooleanSupplier session) {
        var user = users.findById(owner);
        if (user == null || user.getStatus() == null || user.getStatus() != 1 || !Objects.equals(user.getSchoolId(), school)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号学校暂不支持教务同步");
        }
        if (!session.getAsBoolean()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录已变化，请重新登录后同步");
        }
    }

    private void reserve(long owner) {
        if (!active.add(owner)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "正在同步教务，请稍候");
        }
        long now = System.currentTimeMillis();
        lastAttempt.entrySet().removeIf(e -> now - e.getValue() > 60000);
        if (lastAttempt.size() > 2000 || now - lastAttempt.getOrDefault(owner, 0L) < 10000) {
            active.remove(owner);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "请稍等10秒再同步教务");
        }
        if (!capacity.tryAcquire()) {
            active.remove(owner);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "教务连接繁忙，请稍后重试");
        }
        lastAttempt.put(owner, now);
    }

    private void release(long owner) {
        active.remove(owner);
        capacity.release();
    }

    private static String normalizeDate(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String norm = raw.strip().replace('/', '-');
        return norm.length() >= 10 && norm.substring(0, 10).matches("\\d{4}-\\d{2}-\\d{2}") ? norm.substring(0, 10) : truncate(norm, 20);
    }

    private static String normalizeClock(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String norm = raw.strip();
        return norm.matches("\\d{2}:\\d{2}:\\d{2}") ? norm.substring(0, 5) : truncate(norm, 10);
    }

    private static boolean isTruthy(JsonNode node) {
        if (node == null || node.isNull()) return false;
        if (node.isBoolean()) return node.asBoolean();
        String s = node.asText("").strip().toLowerCase(Locale.ROOT);
        return "true".equals(s) || "1".equals(s);
    }

    private static boolean isExplicitlyFalse(JsonNode node) {
        if (node == null || node.isNull()) return false;
        if (node.isBoolean()) return !node.asBoolean();
        String s = node.asText("").strip().toLowerCase(Locale.ROOT);
        return "false".equals(s) || "0".equals(s);
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        String s = value.strip();
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
