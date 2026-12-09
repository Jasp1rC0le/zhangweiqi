package com.campusai.timetable;

import com.campusai.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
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
    private final Semaphore capacity = new Semaphore(8);
    @Lazy
    @Autowired(required = false)
    private EmptyClassroomService emptyClassrooms;
    @Lazy
    @Autowired(required = false)
    private SchoolAcademicSyncService timetableSync;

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

    public record ProfileSummary(
            String name,
            String studentNumber,
            String college,
            String major,
            String className,
            String gradeYear,
            String educationLevel
    ) {}

    public record OtherExamGrade(
            String examName,
            String batchName,
            String scoreText,
            boolean passed,
            String examDate
    ) {}

    public record OtherExamSignup(
            String examName,
            String batchName,
            String status
    ) {}

    public record EarlyWarningItem(
            String type,
            String level,
            String reason,
            String semesterName,
            String date
    ) {}

    public record TextbookItem(
            String title,
            String courseName,
            String author,
            String publisher,
            String isbn
    ) {}

    public record UnscheduledCourse(
            String courseName,
            String teacher,
            String credits,
            String remark
    ) {}

    public record StudyPlanModule(
            String name,
            String requiredCredits,
            String earnedCredits,
            boolean completed
    ) {}

    public record StudyPlanSummary(
            String totalRequiredCredits,
            String totalEarnedCredits,
            List<StudyPlanModule> modules
    ) {
        public static StudyPlanSummary empty() {
            return new StudyPlanSummary(null, null, List.of());
        }
    }

    public record ExtrasSnapshot(
            ProfileSummary profile,
            List<OtherExamGrade> otherExamGrades,
            List<OtherExamSignup> otherExamSignups,
            List<EarlyWarningItem> earlyWarnings,
            List<TextbookItem> textbooks,
            List<UnscheduledCourse> unscheduledCourses,
            StudyPlanSummary studyPlan,
            String syncedAt
    ) {
        public static ExtrasSnapshot empty() {
            return new ExtrasSnapshot(null, List.of(), List.of(), List.of(), List.of(), List.of(), StudyPlanSummary.empty(), null);
        }
    }

    public record RecordsSnapshot(ExamSnapshot exams, GradeSnapshot grades, ExtrasSnapshot extras) {
        public RecordsSnapshot(ExamSnapshot exams, GradeSnapshot grades) {
            this(exams, grades, ExtrasSnapshot.empty());
        }
    }

    public record SyncResult(RecordsSnapshot records, List<String> warnings) {}

    public RecordsSnapshot read(long owner) {
        return new RecordsSnapshot(readExams(owner), readGrades(owner), readExtras(owner));
    }

    public ExtrasSnapshot readExtras(long owner) {
        try {
            var rows = jdbc.query(
                    "SELECT profile_json, other_exams_json, warnings_json, textbooks_json, unscheduled_json, plan_json, synced_at FROM student_academic_profile_extras WHERE user_id = ?",
                    (rs, n) -> {
                        ProfileSummary profile = parseStored(rs.getString("profile_json"), new TypeReference<ProfileSummary>() {}, null);
                        OtherExamPayload other = parseStored(rs.getString("other_exams_json"), new TypeReference<OtherExamPayload>() {}, new OtherExamPayload(List.of(), List.of()));
                        List<EarlyWarningItem> warnings = parseStored(rs.getString("warnings_json"), new TypeReference<List<EarlyWarningItem>>() {}, List.of());
                        List<TextbookItem> textbooks = parseStored(rs.getString("textbooks_json"), new TypeReference<List<TextbookItem>>() {}, List.of());
                        List<UnscheduledCourse> unscheduled = parseStored(rs.getString("unscheduled_json"), new TypeReference<List<UnscheduledCourse>>() {}, List.of());
                        StudyPlanSummary plan = parseStored(rs.getString("plan_json"), new TypeReference<StudyPlanSummary>() {}, StudyPlanSummary.empty());
                        Timestamp ts = rs.getTimestamp("synced_at");
                        return new ExtrasSnapshot(
                                profile,
                                other.grades() == null ? List.of() : other.grades(),
                                other.signups() == null ? List.of() : other.signups(),
                                warnings,
                                textbooks,
                                unscheduled,
                                plan == null ? StudyPlanSummary.empty() : plan,
                                ts == null ? null : ts.toInstant().toString()
                        );
                    },
                    owner
            );
            return rows.isEmpty() ? ExtrasSnapshot.empty() : rows.get(0);
        } catch (DataAccessException ignored) {
            return ExtrasSnapshot.empty();
        }
    }

    private record OtherExamPayload(List<OtherExamGrade> grades, List<OtherExamSignup> signups) {}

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
            SyncResult recordsResult = syncFromAuthenticatedSession(owner, token, secret, programs, session);
            // Best-effort: also hydrate personal timetable & attendance identity on the same zdjw login
            if (timetableSync != null) {
                try {
                    timetableSync.syncFromAuthenticatedSession(owner, user, token, secret, programs, session);
                } catch (RuntimeException ignored) {}
            }
            return recordsResult;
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

        // 3. Fetch extended readable academic info (best-effort per endpoint)
        ProfileSummary profileSummary = null;
        var otherExamGrades = new ArrayList<OtherExamGrade>();
        var otherExamSignups = new ArrayList<OtherExamSignup>();
        var earlyWarnings = new ArrayList<EarlyWarningItem>();
        var textbooks = new ArrayList<TextbookItem>();
        var unscheduledCourses = new ArrayList<UnscheduledCourse>();
        StudyPlanSummary studyPlan = StudyPlanSummary.empty();
        boolean extrasFetched = false;

        for (String program : programs) {
            var baseParams = Map.of("token", token, "biz_type_id", program);
            if (profileSummary == null) {
                try {
                    JsonNode rawBase = client.call("/student/user/get-base-info", baseParams, secret, token);
                    ProfileSummary parsedProfile = parseProfileSummary(rawBase);
                    if (parsedProfile != null) {
                        profileSummary = parsedProfile;
                        extrasFetched = true;
                    }
                } catch (RuntimeException ignored) {
                    try {
                        JsonNode rawDetail = client.call("/student/user/detail", baseParams, secret, token);
                        ProfileSummary parsedProfile = parseProfileSummary(rawDetail);
                        if (parsedProfile != null) {
                            profileSummary = parsedProfile;
                            extrasFetched = true;
                        }
                    } catch (RuntimeException ignored2) {}
                }
            }
            try {
                JsonNode rawOtherGrades = client.call("/student/other/exam/grade", baseParams, secret, token);
                otherExamGrades.addAll(parseOtherExamGrades(rawOtherGrades));
                extrasFetched = true;
            } catch (RuntimeException ignored) {}
            try {
                JsonNode rawOtherSignups = client.call("/student/other/exam/signed-up", baseParams, secret, token);
                otherExamSignups.addAll(parseOtherExamSignups(rawOtherSignups));
                extrasFetched = true;
            } catch (RuntimeException ignored) {}
            try {
                JsonNode rawWarnings = client.call("/student/early-warning/get-std-early-warning", baseParams, secret, token);
                earlyWarnings.addAll(parseEarlyWarnings(rawWarnings));
                extrasFetched = true;
            } catch (RuntimeException ignored) {}
            try {
                JsonNode rawPlan = client.call("/student/course/plan/my-plan", baseParams, secret, token);
                StudyPlanSummary parsedPlan = parseStudyPlan(rawPlan);
                if (parsedPlan != null && (parsedPlan.totalRequiredCredits() != null || !parsedPlan.modules().isEmpty())) {
                    studyPlan = parsedPlan;
                    extrasFetched = true;
                }
            } catch (RuntimeException ignored) {}
            var sem = programCurrentSemesters.get(program);
            if (sem != null) {
                var semParams = Map.of("token", token, "biz_type_id", program, "semester_id", sem.id());
                try {
                    JsonNode rawUnscheduled = client.call("/student/course/schedule/get-unscheduled-lessons", semParams, secret, token);
                    unscheduledCourses.addAll(parseUnscheduledCourses(rawUnscheduled));
                    extrasFetched = true;
                } catch (RuntimeException ignored) {}
                try {
                    JsonNode rawTextbooks = client.call("/student/textbook/order/search", semParams, secret, token);
                    textbooks.addAll(parseTextbooks(rawTextbooks));
                    extrasFetched = true;
                } catch (RuntimeException ignored) {}
            }
        }

        // Best-effort opportunistic refresh of 3-day live empty-classroom snapshots (today + next 2 days)
        if (emptyClassrooms != null && !programs.isEmpty()) {
            try {
                emptyClassrooms.syncWindowFromAuthenticatedSession(school, token, secret, programs.get(0), today, 3);
            } catch (RuntimeException ignored) {}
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
        if (extrasFetched) {
            saveExtras(owner, new ExtrasSnapshot(
                    profileSummary,
                    dedupeByKey(otherExamGrades, g -> g.examName() + "\0" + g.batchName() + "\0" + g.scoreText()),
                    dedupeByKey(otherExamSignups, s -> s.examName() + "\0" + s.batchName() + "\0" + s.status()),
                    dedupeByKey(earlyWarnings, w -> w.type() + "\0" + w.semesterName() + "\0" + w.reason()),
                    dedupeByKey(textbooks, t -> t.title() + "\0" + t.courseName()),
                    dedupeByKey(unscheduledCourses, u -> u.courseName() + "\0" + u.teacher()),
                    studyPlan,
                    null
            ));
        }
        return new SyncResult(read(owner), List.copyOf(warnings));
    }

    private void saveExtras(long owner, ExtrasSnapshot snapshot) {
        try {
            jdbc.update("""
                    INSERT INTO student_academic_profile_extras
                        (user_id, profile_json, other_exams_json, warnings_json, textbooks_json, unscheduled_json, plan_json, synced_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE
                        profile_json = VALUES(profile_json),
                        other_exams_json = VALUES(other_exams_json),
                        warnings_json = VALUES(warnings_json),
                        textbooks_json = VALUES(textbooks_json),
                        unscheduled_json = VALUES(unscheduled_json),
                        plan_json = VALUES(plan_json),
                        synced_at = CURRENT_TIMESTAMP(6),
                        updated_at = CURRENT_TIMESTAMP(6)
                    """,
                    owner,
                    json.writeValueAsString(snapshot.profile()),
                    json.writeValueAsString(new OtherExamPayload(snapshot.otherExamGrades(), snapshot.otherExamSignups())),
                    json.writeValueAsString(snapshot.earlyWarnings()),
                    json.writeValueAsString(snapshot.textbooks()),
                    json.writeValueAsString(snapshot.unscheduledCourses()),
                    json.writeValueAsString(snapshot.studyPlan())
            );
        } catch (Exception ignored) {
            // Optional table before migration must not break core exam/grade sync
        }
    }

    static ProfileSummary parseProfileSummary(JsonNode response) {
        JsonNode root = SchoolAcademicParser.data(response);
        if (root == null) return null;
        if (root.isArray() && !root.isEmpty()) root = root.get(0);
        if (!root.isObject()) return null;
        String name = truncate(SchoolAcademicParser.text(root, "name", "user_name", "std_name", "student_name"), 60);
        String code = truncate(SchoolAcademicParser.text(root, "code", "user_code", "student_code", "std_code", "studentNumber"), 60);
        String college = truncate(SchoolAcademicParser.text(root, "department", "department_name", "college", "college_name", "faculty"), 100);
        String major = truncate(SchoolAcademicParser.text(root, "major", "major_name", "specialty", "specialty_name"), 100);
        String className = truncate(SchoolAcademicParser.text(root, "adminclass", "adminclass_name", "class_name", "className", "squad"), 100);
        String gradeYear = truncate(SchoolAcademicParser.text(root, "grade", "grade_year", "enroll_year"), 20);
        String level = truncate(SchoolAcademicParser.text(root, "education", "education_name", "level", "biz_type_name"), 40);
        if (name.isBlank() && code.isBlank() && college.isBlank() && major.isBlank() && className.isBlank()) return null;
        return new ProfileSummary(name, code, college, major, className, gradeYear, level);
    }

    static List<OtherExamGrade> parseOtherExamGrades(JsonNode response) {
        JsonNode list = extractArray(response, "grades", "list", "rows", "items", "records");
        if (list == null) return List.of();
        var out = new ArrayList<OtherExamGrade>();
        for (var node : list) {
            if (!node.isObject() || out.size() >= 100) continue;
            String name = truncate(SchoolAcademicParser.text(node, "exam_name", "examName", "category_name", "categoryName", "name", "subject_name"), 120);
            if (name.isBlank()) continue;
            String batch = truncate(SchoolAcademicParser.text(node, "batch_name", "batchName", "semester_name", "semesterName", "term"), 100);
            String score = truncate(SchoolAcademicParser.text(node, "score_text", "scoreText", "score", "grade", "result"), 40);
            boolean passed = !isExplicitlyFalse(node.get("passed")) && !score.contains("未通过") && !score.contains("不及格");
            String examDate = normalizeDate(SchoolAcademicParser.text(node, "exam_date", "examDate", "date"));
            out.add(new OtherExamGrade(name, batch, score, passed, examDate));
        }
        return List.copyOf(out);
    }

    static List<OtherExamSignup> parseOtherExamSignups(JsonNode response) {
        JsonNode list = extractArray(response, "signups", "list", "rows", "items", "records");
        if (list == null) return List.of();
        var out = new ArrayList<OtherExamSignup>();
        for (var node : list) {
            if (!node.isObject() || out.size() >= 60) continue;
            String name = truncate(SchoolAcademicParser.text(node, "exam_name", "examName", "subject_name", "name", "batch_name"), 120);
            if (name.isBlank()) continue;
            String batch = truncate(SchoolAcademicParser.text(node, "batch_name", "batchName", "semester_name", "term"), 100);
            String status = truncate(SchoolAcademicParser.text(node, "status_name", "statusName", "state_name", "status", "audit_status"), 40);
            out.add(new OtherExamSignup(name, batch, status.isBlank() ? "已报名" : status));
        }
        return List.copyOf(out);
    }

    static List<EarlyWarningItem> parseEarlyWarnings(JsonNode response) {
        JsonNode list = extractArray(response, "warnings", "list", "rows", "items", "records");
        if (list == null) return List.of();
        var out = new ArrayList<EarlyWarningItem>();
        for (var node : list) {
            if (!node.isObject() || out.size() >= 60) continue;
            String type = truncate(SchoolAcademicParser.text(node, "warning_type", "warningType", "type_name", "type", "name"), 80);
            String reason = truncate(SchoolAcademicParser.text(node, "reason", "description", "content", "remark", "detail"), 240);
            if (type.isBlank() && reason.isBlank()) continue;
            String level = truncate(SchoolAcademicParser.text(node, "level_name", "levelName", "level", "warning_level"), 40);
            String sem = truncate(SchoolAcademicParser.text(node, "semester_name", "semesterName", "term"), 80);
            String date = normalizeDate(SchoolAcademicParser.text(node, "create_time", "created_at", "date", "warning_date"));
            out.add(new EarlyWarningItem(type.isBlank() ? "学业预警" : type, level, reason, sem, date));
        }
        return List.copyOf(out);
    }

    static List<TextbookItem> parseTextbooks(JsonNode response) {
        JsonNode list = extractArray(response, "textbooks", "orders", "list", "rows", "items", "records");
        if (list == null) return List.of();
        var out = new ArrayList<TextbookItem>();
        for (var node : list) {
            if (!node.isObject() || out.size() >= 80) continue;
            String title = truncate(SchoolAcademicParser.text(node, "textbook_name", "textbookName", "book_name", "bookName", "name", "title"), 140);
            if (title.isBlank()) continue;
            String course = truncate(SchoolAcademicParser.text(node, "course_name", "courseName", "lesson_name"), 120);
            String author = truncate(SchoolAcademicParser.text(node, "author", "chief_editor"), 80);
            String publisher = truncate(SchoolAcademicParser.text(node, "publisher", "press", "press_name"), 100);
            String isbn = truncate(SchoolAcademicParser.text(node, "isbn", "book_isbn"), 40);
            out.add(new TextbookItem(title, course, author, publisher, isbn));
        }
        return List.copyOf(out);
    }

    static List<UnscheduledCourse> parseUnscheduledCourses(JsonNode response) {
        JsonNode list = extractArray(response, "lessons", "courses", "list", "rows", "items");
        if (list == null) return List.of();
        var out = new ArrayList<UnscheduledCourse>();
        for (var node : list) {
            if (!node.isObject() || out.size() >= 80) continue;
            String name = truncate(SchoolAcademicParser.text(node, "course_name", "courseName", "name"), 120);
            if (name.isBlank()) continue;
            String teacher = truncate(SchoolAcademicParser.text(node, "teacher_name", "teacherName", "teachers", "teacher"), 80);
            String credits = truncate(SchoolAcademicParser.text(node, "credits", "course_credit", "credit"), 16);
            String remark = truncate(SchoolAcademicParser.text(node, "remark", "schedule_text", "arrange_info", "course_type"), 160);
            out.add(new UnscheduledCourse(name, teacher, credits, remark));
        }
        return List.copyOf(out);
    }

    static StudyPlanSummary parseStudyPlan(JsonNode response) {
        JsonNode root = SchoolAcademicParser.data(response);
        if (root == null || root.isNull()) return StudyPlanSummary.empty();
        if (root.isArray() && !root.isEmpty() && root.get(0).isObject()) {
            var modules = parsePlanModules(root);
            return new StudyPlanSummary(null, null, modules);
        }
        if (!root.isObject()) return StudyPlanSummary.empty();
        String required = blankToNull(truncate(SchoolAcademicParser.text(root, "required_credits", "requiredCredits", "require_credits", "plan_credits", "total_credits"), 24));
        String earned = blankToNull(truncate(SchoolAcademicParser.text(root, "earned_credits", "earnedCredits", "completed_credits", "passed_credits", "actual_credits"), 24));
        JsonNode modList = extractArray(root, "modules", "groups", "course_groups", "courseGroups", "children", "list", "rows");
        return new StudyPlanSummary(required, earned, parsePlanModules(modList));
    }

    private static List<StudyPlanModule> parsePlanModules(JsonNode list) {
        if (list == null || !list.isArray()) return List.of();
        var out = new ArrayList<StudyPlanModule>();
        for (var node : list) {
            if (!node.isObject() || out.size() >= 40) continue;
            String name = truncate(SchoolAcademicParser.text(node, "name", "group_name", "groupName", "module_name", "course_type"), 100);
            if (name.isBlank()) continue;
            String req = truncate(SchoolAcademicParser.text(node, "required_credits", "requiredCredits", "require_credits", "credits"), 20);
            String earned = truncate(SchoolAcademicParser.text(node, "earned_credits", "earnedCredits", "completed_credits", "passed_credits"), 20);
            boolean completed = isTruthy(node.get("completed")) || isTruthy(node.get("passed"));
            out.add(new StudyPlanModule(name, req, earned, completed));
        }
        return List.copyOf(out);
    }

    private static JsonNode extractArray(JsonNode response, String... keys) {
        JsonNode root = SchoolAcademicParser.data(response);
        if (root == null || root.isNull()) return null;
        if (root.isArray()) return root;
        if (root.isObject()) {
            for (String key : keys) {
                JsonNode child = root.get(key);
                if (child != null && child.isArray()) return child;
            }
        }
        return null;
    }

    private static <T> List<T> dedupeByKey(List<T> items, java.util.function.Function<T, String> keyFn) {
        var seen = new LinkedHashSet<String>();
        var out = new ArrayList<T>();
        for (T item : items) {
            if (seen.add(keyFn.apply(item))) out.add(item);
        }
        return List.copyOf(out);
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
        if (!capacity.tryAcquire()) {
            active.remove(owner);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "教务连接繁忙，请稍后重试");
        }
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
