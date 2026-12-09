package com.campusai.timetable;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.campusai.teaching.CheckInDeviceReviews;
import com.campusai.teaching.TeachingService;
import com.campusai.timetable.PersonalRollCallSplit.FormalSlot;
import com.campusai.timetable.PersonalRollCallSplit.Slot;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** A verified school login can attach one exact active roster identity; it never creates memberships or staff grants. */
@Service
public class SchoolAcademicAttendanceBridge {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(SchoolAcademicAttendanceBridge.class);
    private final JdbcTemplate db;
    private final CourseScheduleService schedules;
    private final TeachingService teaching;
    private final boolean enabled;
    private final SchoolAcademicSyncReceipts receipts;

    public SchoolAcademicAttendanceBridge(JdbcTemplate db, CourseScheduleService schedules,
            TeachingService teaching, @Value("${app.teaching.enabled:false}") boolean enabled) {
        this(db,schedules,teaching,null,enabled);
    }
    @Autowired public SchoolAcademicAttendanceBridge(JdbcTemplate db,CourseScheduleService schedules,TeachingService teaching,SchoolAcademicSyncReceipts receipts,@Value("${app.teaching.enabled:false}") boolean enabled){this.db=db;this.schedules=schedules;this.teaching=teaching;this.receipts=receipts;this.enabled=enabled;}

    public record Comparison(int imported, int attendance, int matched, int importedOnly, int attendanceOnly) {}
    public record Link(String state, Comparison comparison, @JsonInclude(JsonInclude.Include.NON_NULL) LinkIssue issue) {
        public Link(String state, Comparison comparison) { this(state, comparison, null); }
    }
    public record Committed(CourseScheduleService.State state, LinkIssue attendanceIssue) {}
    public enum LinkIssue {
        PROFILE_INCOMPLETE("教务学籍资料不完整，请联系管理员核对教务资料。"),
        MEMBERSHIP_REVIEW("教务已核验，当前没有有效在读记录。请管理员核对转班、转出或在读状态。"),
        ACTIVE_ROSTER_MISSING("教务已核验，尚未找到此学号的有效在读记录。请管理员补全或核对考勤名单后再关联。"),
        ROSTER_AMBIGUOUS("教务已核验，但考勤学籍记录不唯一。请联系管理员核对名单。"),
        NAME_MISMATCH("教务已核验，姓名与考勤名单不一致。请联系管理员核对名单。"),
        COLLEGE_MISMATCH("教务已核验，学院与考勤名单不一致。请联系管理员核对名单。"),
        CLASS_ALIAS_AMBIGUOUS("教务已核验，但班级简称无法唯一对应考勤名单。请管理员核对完整班级名称。"),
        CLASS_MISMATCH("教务已核验，班级与考勤名单不一致。请联系管理员核对名单。"),
        ADMIN_UNBOUND("此学籍已由管理员解除关联，请联系管理员重新核对。");

        private final String message;

        LinkIssue(String message) { this.message = message; }
    }
    private record Binding(String number, String name, String college, String className, String classId) {}
    private enum ClassMatch { EXACT, EQUIVALENT, OMITTED, MISMATCH, AMBIGUOUS }
    private record Occurrence(Slot slot, String teacher) {
        boolean matchesTeacher(String officialTeacher) {
            return teacher.isEmpty() || teacher.equals(officialTeacher);
        }
    }

    /** One authoritative student identity may be returned with different program labels. */
    SchoolAcademicSyncService.Profile resolveProgramProfile(long school, List<SchoolAcademicSyncService.Profile> profiles) {
        if (!enabled || profiles.size() == 1) return profiles.get(0);
        var matches = new LinkedHashMap<String, SchoolAcademicSyncService.Profile>();
        for (var profile : profiles) {
            var rows = db.queryForList("""
                    SELECT s.id,s.name,b.college,b.name AS class_name,b.id AS class_id
                    FROM teaching_students s
                    JOIN teaching_intake_memberships m ON m.school_id=s.school_id AND m.student_id=s.id
                        AND m.class_id=s.class_id AND m.status='active'
                    JOIN teaching_classes b ON b.school_id=s.school_id AND b.id=m.class_id
                    WHERE s.school_id=? AND s.student_number=?
                    """, school, clean(profile.studentNumber()));
            if (rows.size() != 1) continue;
            var row = rows.get(0);
            if (!label((String) row.get("name")).equals(label(profile.name()))
                    || !matchesCollege((String) row.get("college"), profile.college())) continue;
            var match = classMatch(school, (String) row.get("class_id"),
                    (String) row.get("class_name"), profile.className(), profile.college());
            if (match == ClassMatch.EXACT) matches.put((String) row.get("id"), profile);
            else if (match == ClassMatch.EQUIVALENT || match == ClassMatch.OMITTED) matches.putIfAbsent((String) row.get("id"), profile);
        }
        if (matches.size() == 1) return matches.values().iterator().next();
        var first = profiles.get(0);
        if (matches.isEmpty() && profiles.stream().allMatch(profile ->
                clean(profile.studentNumber()).equals(clean(first.studentNumber()))
                        && label(profile.name()).equals(label(first.name())))) return first;
        throw error(409, "教务返回了多个不同学籍，暂时无法确认唯一的考勤学籍");
    }

    private static ResponseStatusException error(int status, String message) {
        return new ResponseStatusException(HttpStatus.valueOf(status), message);
    }
    private static String clean(String value) { return value == null ? "" : value.strip(); }
    private static String label(String value) {
        return Normalizer.normalize(clean(value), Normalizer.Form.NFKC).codePoints()
                .filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c))
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
    private static boolean matchesCollege(String rosterCollege, String schoolCollege) {
        String verified = label(schoolCollege);
        // The original Zhongde intake labels the school "中德" when the department was not supplied.
        return verified.isEmpty() || "中德".equals(label(rosterCollege)) || label(rosterCollege).equals(verified);
    }
    private ClassMatch classMatch(long school, String classId, String rosterName, String verifiedName, String college) {
        String verified = label(verifiedName);
        if (verified.isEmpty()) return ClassMatch.OMITTED;
        if (label(rosterName).equals(verified)) return ClassMatch.EXACT;
        if (!AcademicClassNames.sameMeaning(rosterName, verifiedName)) return ClassMatch.MISMATCH;
        // Never infer a cohort or choose a similar class from the student's number or nickname.
        // A shorter school label is accepted only when the active catalog makes its meaning unique.
        var catalog = db.queryForList("SELECT DISTINCT b.id,b.college,b.name FROM teaching_classes b " +
                "JOIN teaching_intake_memberships m ON m.school_id=b.school_id AND m.class_id=b.id " +
                "JOIN teaching_students s ON s.school_id=m.school_id AND s.id=m.student_id AND s.class_id=m.class_id " +
                "WHERE b.school_id=? AND m.status='active' ORDER BY b.id LIMIT 501", school);
        if (catalog.size() > 500) return ClassMatch.AMBIGUOUS;
        var matches = catalog.stream().filter(row -> matchesCollege((String) row.get("college"), college)
                && AcademicClassNames.sameMeaning((String) row.get("name"), verifiedName)).toList();
        if (matches.size() > 1) return ClassMatch.AMBIGUOUS;
        return matches.size() == 1 && classId.equals(matches.get(0).get("id"))
                ? ClassMatch.EQUIVALENT : ClassMatch.MISMATCH;
    }
    private void owner(long user, long school, BooleanSupplier session, boolean lock) {
        if (db.queryForList("SELECT id FROM users WHERE id=? AND school_id=? AND status=1" +
                (lock ? " FOR UPDATE" : ""), Long.class, user, school).size() != 1)
            throw error(403, "账号或学校已变化，未同步课表");
        if (!session.getAsBoolean()) throw error(401, "登录已变化，请重新读取课表");
    }
    private String binding(long user, long school, SchoolAcademicSyncService.Profile profile, boolean lock) {
        if (!enabled) return "DISABLED";
        // No search by submitted student number, name or class: never disclose or claim another roster row.
        var rows = db.query("SELECT s.student_number,s.name,b.college,b.name,b.id FROM teaching_students s " +
                "JOIN teaching_classes b ON b.id=s.class_id AND b.school_id=s.school_id " +
                "WHERE s.user_id=? AND s.school_id=? LIMIT 2" + (lock ? " FOR UPDATE" : ""),
                (r, n) -> new Binding(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5)), user, school);
        if (rows.isEmpty()) return "UNLINKED";
        if (rows.size() != 1) throw error(409, "考勤身份关联不唯一，请管理员核对；未覆盖课表");
        if (profile == null || clean(profile.studentNumber()).isEmpty() || label(profile.name()).isEmpty())
            throw error(422, "教务未返回完整学籍，未覆盖已有考勤关联课表");
        var row = rows.get(0);
        if (!clean(row.number()).equals(clean(profile.studentNumber())) || !label(row.name()).equals(label(profile.name())))
            throw error(409, "教务学籍与当前考勤绑定不一致，请核对教务账号；未覆盖课表");
        if (!matchesCollege(row.college(), profile.college())) return "CLASS_REVIEW";
        ClassMatch match = classMatch(school, row.classId(), row.className(), profile.className(), profile.college());
        if (match == ClassMatch.MISMATCH || match == ClassMatch.AMBIGUOUS) return "CLASS_REVIEW";
        return "LINKED";
    }

    // This private method is reached only after SchoolAcademicSyncService has authenticated
    // against the school and parsed its server response. No HTTP input accepts a profile.
    private LinkIssue linkBlocked(long user, long school, LinkIssue reason) {
        // The reason is operational evidence; school credentials and profile values are never logged.
        LOG.warn("academic_identity_link_blocked school={} owner={} reason={}", school, user, reason);
        return reason;
    }

    private LinkIssue linkVerifiedProfile(long user,long school,SchoolAcademicSyncService.Profile profile,BooleanSupplier session) {
        if(!enabled)return null;
        // Same lock order as registration and manual claim review, including the account FK.
        db.queryForList("SELECT id FROM users WHERE school_id=? AND role='ADMIN' ORDER BY id FOR UPDATE",school);
        owner(user,school,session,true);
        if(!db.queryForList("SELECT id FROM teaching_students WHERE school_id=? AND user_id=?",school,user).isEmpty())return null;
        // Only the authenticated student number and name identify a person. The current
        // authorized roster supplies any omitted display labels without creating a membership.
        if(profile==null||clean(profile.studentNumber()).isEmpty()||label(profile.name()).isEmpty())
            return linkBlocked(user,school,LinkIssue.PROFILE_INCOMPLETE);
        var candidates=db.queryForList("SELECT s.id,s.user_id,s.name,b.id AS class_id,b.college,b.name AS class_name FROM teaching_students s JOIN teaching_intake_memberships m ON m.student_id=s.id AND m.school_id=s.school_id AND m.status='active' JOIN teaching_classes b ON b.id=m.class_id AND b.school_id=m.school_id WHERE s.school_id=? AND s.student_number=? AND s.class_id=m.class_id FOR UPDATE",school,clean(profile.studentNumber()));
        if(candidates.isEmpty()) {
            boolean known = !db.queryForList("SELECT id FROM teaching_students WHERE school_id=? AND student_number=? LIMIT 2", school, clean(profile.studentNumber())).isEmpty();
            return linkBlocked(user,school,known ? LinkIssue.MEMBERSHIP_REVIEW : LinkIssue.ACTIVE_ROSTER_MISSING);
        }
        if(candidates.size()!=1)
            return linkBlocked(user,school,LinkIssue.ROSTER_AMBIGUOUS);
        com.campusai.teaching.TeachingAcademicIdentifiers.requireStudentNumber(clean(profile.studentNumber()));
        var row=candidates.get(0);String student=(String)row.get("id");
        if(!label((String)row.get("name")).equals(label(profile.name())))
            return linkBlocked(user,school,LinkIssue.NAME_MISMATCH);
        if(!matchesCollege((String)row.get("college"),profile.college()))
            return linkBlocked(user,school,LinkIssue.COLLEGE_MISMATCH);
        ClassMatch match = classMatch(school,(String)row.get("class_id"),(String)row.get("class_name"),profile.className(),profile.college());
        if(match == ClassMatch.AMBIGUOUS)
            return linkBlocked(user,school,LinkIssue.CLASS_ALIAS_AMBIGUOUS);
        if(match == ClassMatch.MISMATCH)
            return linkBlocked(user,school,LinkIssue.CLASS_MISMATCH);
        if(row.get("user_id")!=null)throw error(409,"此教务学籍已关联其他账号，请联系管理员核对；没有覆盖已有绑定");
        // An explicit administrative unbind is never reversed by another login.
        if(!db.queryForList("SELECT id FROM teaching_binding_audit WHERE school_id=? AND student_id=? AND old_user_id IS NOT NULL AND new_user_id IS NULL LIMIT 1",school,student).isEmpty())
            return linkBlocked(user,school,LinkIssue.ADMIN_UNBOUND);
        String verifiedNumber = clean(profile.studentNumber());
        var claims = db.queryForList("SELECT student_number,status FROM teaching_student_claims WHERE school_id=? AND user_id=? FOR UPDATE", school, user);
        if (!claims.isEmpty()) {
            var claim = claims.get(0);
            Object status = claim.get("status");
            boolean unverified = "PENDING".equals(status) || "REJECTED".equals(status);
            if (!unverified && !verifiedNumber.equals(clean((String) claim.get("student_number"))))
                throw error(409, "教务学籍与已有核验记录不一致，请核对教务账号");
        }
        if(db.update("UPDATE teaching_students SET user_id=? WHERE school_id=? AND id=? AND user_id IS NULL",user,school,student)!=1)throw error(409,"学籍关联刚刚变化，请重新读取");
        CheckInDeviceReviews.retireStudentAuthorization(db, school, student);
        db.update("INSERT INTO teaching_binding_audit(id,school_id,student_id,actor_id,old_user_id,new_user_id,recorded_at) VALUES(?,?,?,?,NULL,?,?)",UUID.randomUUID().toString(),school,student,user,user,java.sql.Timestamp.from(java.time.Instant.now()));
        if (claims.isEmpty()) {
            db.update("INSERT INTO teaching_student_claims(school_id,user_id,student_number,status,reviewer_id,evidence_ref) VALUES(?,?,?,'APPROVED',?,'SCHOOL_LOGIN_VERIFIED')",
                    school,user,verifiedNumber,user);
        } else {
            db.update("UPDATE teaching_student_claims SET student_number=?,status='APPROVED',reviewer_id=?,evidence_ref='SCHOOL_LOGIN_VERIFIED' WHERE school_id=? AND user_id=?",
                    verifiedNumber,user,school,user);
        }
        if (db.update("UPDATE teaching_claim_versions SET revision=revision+1 WHERE school_id=? AND user_id=?",school,user)==0)
            db.update("INSERT INTO teaching_claim_versions(school_id,user_id,revision) VALUES(?,?,1)",school,user);
        int revision=db.queryForObject("SELECT revision FROM teaching_claim_versions WHERE school_id=? AND user_id=?",Integer.class,school,user);
        db.update("INSERT INTO teaching_claim_audit(id,school_id,user_id,revision,actor_id,action,student_number,status,evidence_ref) VALUES(?,?,?,?,?,'ACADEMIC_LINK',?,'APPROVED','SCHOOL_LOGIN_VERIFIED')",
                UUID.randomUUID().toString(),school,user,revision,user,verifiedNumber);
        return null;
    }

    @Transactional(timeout = 15)
    public void verifyIdentity(long user, long school, SchoolAcademicSyncService.Profile profile, BooleanSupplier session) {
        owner(user, school, session, false);
        if (!enabled) throw error(503, "学籍核验暂未开放");
        LinkIssue blocked = linkVerifiedProfile(user, school, profile, session);
        owner(user, school, session, true);
        String state = binding(user, school, profile, true);
        if ("UNLINKED".equals(state))
            throw error(422, blocked == null ? "教务已核验，当前考勤名单未能匹配你的学籍。请联系管理员核对。" : blocked.message);
        if ("CLASS_REVIEW".equals(state))
            throw error(409, "教务班级与考勤名单不一致，请联系管理员核对。");
    }

    private LinkIssue prepareBinding(long user, long school, SchoolAcademicSyncService.Profile profile, BooleanSupplier session) {
        owner(user, school, session, false);
        var issue = linkVerifiedProfile(user, school, profile, session);
        owner(user, school, session, true);
        return "UNLINKED".equals(binding(user, school, profile, true)) ? issue : null;
    }

    @Transactional(timeout = 15)
    public Committed commit(long user, CourseScheduleService.Input input,
            SchoolAcademicSyncService.Profile profile, long school, BooleanSupplier session) {
        var issue = prepareBinding(user, school, profile, session);
        // Binding locks and the revision-protected schedule save share this transaction.
        return new Committed(schedules.saveAcademicImported(user, input, school, session), issue);
    }

    @Transactional(timeout = 15)
    public Committed commitWithReceipt(long user, CourseScheduleService.Input input, SchoolAcademicSyncService.Profile profile,
            long school, BooleanSupplier session, String requestId, int occurrences, int weeks, String firstDate) {
        var issue = prepareBinding(user, school, profile, session);
        if(receipts==null)throw error(503,"同步回执服务未就绪，本次未保存");
        SchoolAcademicSyncReceipts.validId(requestId);
        if(receipts.find(user,school,requestId)!=null)throw error(409,"此同步已保存，请读取同步结果");
        var saved = schedules.saveAcademicImported(user, input, school, session);
        receipts.record(user, school, requestId, input.revision(), saved.schedule(), occurrences, weeks, firstDate, issue);
        return new Committed(saved, issue);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public Link reconcile(long user, CourseScheduleService.Input input, SchoolAcademicSyncService.Profile profile,
            long school, LocalDate from, LocalDate to, BooleanSupplier session) {
        owner(user, school, session, false);
        String state = binding(user, school, profile, false);
        if (!"LINKED".equals(state)) return new Link(state, null);
        if (from == null || to == null || to.isBefore(from) || to.isAfter(from.plusDays(209)))
            throw error(422, "考勤核对日期超出范围");
        var imported = new ArrayList<Occurrence>();
        for (var course : input.courses()) {
            var span = CampusBellSchedule.span(course.startPeriod(), course.endPeriod());
            String start = course.startPeriod() == null ? course.startTime() : span == null ? null : span.start();
            String end = course.startPeriod() == null ? course.endTime() : span == null ? null : span.end();
            if (start == null || end == null) throw error(422, "课程钟点待核对");
            for (int week : course.weeks()) {
                LocalDate date = input.firstMonday().plusWeeks(week - 1).plusDays(course.weekday() - 1);
                if (!date.isBefore(from) && !date.isAfter(to))
                    imported.add(new Occurrence(new Slot(date, start, end, course.name(), course.room()), clean(course.teacher())));
            }
        }
        var lessons = new LinkedHashMap<String, TeachingService.ScheduleLesson>();
        var seenIds = new HashSet<String>();
        int reads = 0;
        for (LocalDate first = from; !first.isAfter(to); first = first.plusDays(31)) {
            LocalDate last = first.plusDays(30).isAfter(to) ? to : first.plusDays(30);
            int expected = -1, seen = 0;
            for (int page = 0; ; page++) {
                if (++reads > 60) throw error(422, "考勤课次过多，请分段核对");
                owner(user, school, session, false);
                // Reuse the same STUDENT authorization, withdrawal and historical-scope rules as calendar export.
                var result = teaching.scheduleExportPage(user, "STUDENT", first, last, null, page);
                if (result == null || result.items() == null || result.total() < 0 || result.total() > 5000 ||
                        (expected >= 0 && expected != result.total()) || result.items().size() > 100)
                    throw error(409, "考勤课次已变化，请重新核对");
                expected = result.total(); seen += result.items().size();
                if (seen > expected || (seen < expected && result.items().size() != 100)) throw error(409, "考勤课次不完整");
                for (var lesson : result.items()) {
                    if (lesson == null || lesson.id() == null || !seenIds.add(lesson.id())
                            || lesson.startsAt() == null || lesson.endsAt() == null || !lesson.endsAt().isAfter(lesson.startsAt()) ||
                            lesson.startsAt().atZone(TeachingService.ZONE).toLocalDate().isBefore(first) ||
                            lesson.startsAt().atZone(TeachingService.ZONE).toLocalDate().isAfter(last))
                        throw error(409, "考勤课次不完整或有重复，请重新核对");
                    if (!lesson.cancelled()) lessons.put(lesson.id(), lesson);
                }
                if (lessons.size() > 5000) throw error(422, "考勤课次过多，请分段核对");
                if (seen == expected) break;
            }
        }
        var importsBySlot = imported.stream().collect(Collectors.groupingBy(Occurrence::slot));
        var groups = new LinkedHashMap<String, List<TeachingService.RollCallWindow>>();
        if (school == 1 && !lessons.isEmpty()) {
            for (LocalDate first = from; !first.isAfter(to); first = first.plusDays(7)) {
                owner(user, school, session, false);
                for (var window : teaching.rollCallWindows(user, "STUDENT", first, null))
                    groups.computeIfAbsent(window.parentId(), ignored -> new ArrayList<>()).add(window);
            }
        }
        var official = attendanceOccurrences(school, lessons, importsBySlot, groups.values());
        var officialBySlot = official.stream().collect(Collectors.groupingBy(Occurrence::slot));
        int matched = 0;
        for (var group : importsBySlot.entrySet()) {
            var peers = officialBySlot.getOrDefault(group.getKey(), List.of());
            if (group.getValue().size() == 1 && peers.size() == 1
                    && group.getValue().get(0).matchesTeacher(peers.get(0).teacher())) matched++;
        }
        owner(user, school, session, false);
        return new Link("LINKED", new Comparison(imported.size(), official.size(), matched,
                imported.size() - matched, official.size() - matched));
    }

    private static List<Occurrence> attendanceOccurrences(long school, Map<String, TeachingService.ScheduleLesson> lessons,
            Map<Slot, List<Occurrence>> imports, Collection<List<TeachingService.RollCallWindow>> recordedGroups) {
        var result = new ArrayList<Occurrence>();
        var used = new HashSet<String>();
        var recordedIds = new HashSet<String>();
        for (var windows : recordedGroups) {
            windows.forEach(window -> recordedIds.add(window.lessonId()));
            var first = windows.get(0);
            var whole = new Slot(first.originalStart(), first.originalEnd(), first.name(), first.room());
            var spans = whole.segments(school);
            if (spans.size() < 2 || windows.size() != spans.size()) continue;
            var parts = new ArrayList<FormalSlot>();
            for (int i = 0; i < windows.size(); i++) {
                var window = windows.get(i);
                var lesson = lessons.get(window.lessonId());
                var expected = whole.during(spans.get(i));
                if (lesson == null || !expected.equals(slot(lesson))
                        || !whole.start().equals(window.originalStart()) || !whole.end().equals(window.originalEnd())
                        || hasDirectImport(imports, expected, clean(lesson.teacher()))) break;
                var part = formal(lesson);
                if (!parts.isEmpty() && !parts.get(0).sameOffering(part)) break;
                parts.add(part);
            }
            if (parts.size() == windows.size()) addGroup(result, used, whole, parts);
        }

        // Older schedules store the parts separately. A complete, unique set from one
        // teaching group can cover a long import; ambiguous or partial sets stay visible.
        var lessonsBySlot = new HashMap<Slot, List<FormalSlot>>();
        for (var lesson : lessons.values())
            lessonsBySlot.computeIfAbsent(slot(lesson), ignored -> new ArrayList<>()).add(formal(lesson));
        var candidates = new LinkedHashMap<Slot, List<FormalSlot>>();
        var partUses = new HashMap<String, Integer>();
        imports.forEach((whole, copies) -> {
            if (copies.size() != 1) return;
            var spans = whole.segments(school);
            var parts = PersonalRollCallSplit.legacyParts(whole, copies.get(0).teacher(), spans, lessonsBySlot);
            if (parts.isEmpty() || parts.stream().anyMatch(part -> recordedIds.contains(part.id()))) return;
            for (int i = 0; i < spans.size(); i++)
                if (hasDirectImport(imports, whole.during(spans.get(i)), parts.get(i).teacher())) return;
            candidates.put(whole, parts);
            parts.forEach(part -> partUses.merge(part.id(), 1, Integer::sum));
        });
        candidates.forEach((whole, parts) -> {
            if (parts.stream().allMatch(part -> partUses.get(part.id()) == 1)) addGroup(result, used, whole, parts);
        });
        for (var lesson : lessons.values())
            if (!used.contains(lesson.id())) result.add(new Occurrence(slot(lesson), clean(lesson.teacher())));
        return result;
    }

    private static boolean hasDirectImport(Map<Slot, List<Occurrence>> imports, Slot slot, String teacher) {
        return imports.getOrDefault(slot, List.of()).stream().anyMatch(copy -> copy.matchesTeacher(teacher));
    }

    private static void addGroup(List<Occurrence> result, Set<String> used, Slot whole, List<FormalSlot> parts) {
        result.add(new Occurrence(whole, parts.get(0).teacher()));
        parts.forEach(part -> used.add(part.id()));
    }

    private static Slot slot(TeachingService.ScheduleLesson lesson) {
        return new Slot(lesson.startsAt(), lesson.endsAt(), lesson.course(), lesson.room());
    }

    private static FormalSlot formal(TeachingService.ScheduleLesson lesson) {
        return new FormalSlot(lesson.id(), lesson.classId(), lesson.className(), lesson.teacherId(), clean(lesson.teacher()));
    }
}
