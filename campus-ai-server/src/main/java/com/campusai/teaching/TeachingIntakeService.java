package com.campusai.teaching;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

/** Candidate intake shares the application database but never grants by source name. */
@Service
public class TeachingIntakeService {
    private final JdbcTemplate db;
    private final TeachingService teaching;
    private final TeachingIdentityService identities;
    private final boolean enabled;
    private final int pilotClass;
    public TeachingIntakeService(JdbcTemplate db,TeachingService teaching,TeachingIdentityService identities,boolean enabled) {this(db,teaching,identities,enabled,0);}
    @org.springframework.beans.factory.annotation.Autowired
    public TeachingIntakeService(JdbcTemplate db,TeachingService teaching,TeachingIdentityService identities,
            @Value("${app.teaching.intake-enabled:false}") boolean enabled,
            @Value("${app.teaching.intake-pilot-class:0}") int pilotClass) {
        if(pilotClass<0||pilotClass>4)throw new IllegalArgumentException("Invalid pilot class");
        this.db=db;this.teaching=teaching;this.identities=identities;this.enabled=enabled;this.pilotClass=pilotClass;
    }
    public record Student(String number,String name,int classNumber,String status) {}
    public record Candidate(String key,int classNumber,String course,String code,String teacherLabel,int weekday,int firstPeriod,int lastPeriod,String weeks,String room) {}
    public record Intake(List<Student> students,List<Candidate> candidates) {}
    public record Approval(long teacherId,String employeeNumber,String evidenceRef,LocalDate firstMonday,String startTime,String endTime,String semester,List<String> studentIds,boolean enrollmentConfirmed,boolean practiceWeekConfirmed,boolean continuousPractice,boolean jointClassConfirmed) {
 public Approval(long teacherId,String employeeNumber,String evidenceRef,LocalDate firstMonday,String startTime,String endTime,String semester,List<String> studentIds,boolean enrollmentConfirmed){this(teacherId,employeeNumber,evidenceRef,firstMonday,startTime,endTime,semester,studentIds,enrollmentConfirmed,false,false,false);}
 }
    private static ResponseStatusException error(int code,String message){return new ResponseStatusException(HttpStatus.valueOf(code),message);}
    public static String id(long school,String kind,String value){return UUID.nameUUIDFromBytes((school+":"+kind+":"+value).getBytes(StandardCharsets.UTF_8)).toString();}
    private long principal(long actor,boolean admin){
        if(!enabled)throw error(503,"中德资料导入尚未启用");
        var rows=db.queryForList("SELECT school_id,role FROM users WHERE id=? AND status=1 AND school_id>0",actor);
        if(rows.isEmpty() || (admin&&!"ADMIN".equals(rows.get(0).get("role"))))throw error(403,"需要本校管理员核验");
        return ((Number)rows.get(0).get("school_id")).longValue();
    }
    private static String text(String value,int max){if(value==null||value.isBlank()||value.length()>max||value.chars().anyMatch(Character::isISOControl))throw error(400,"资料字段无效");return value.trim();}
    private static void classNumber(int n){if(n<1||n>4)throw error(400,"班级范围无效");}
    static int sourceClassNumber(long school, String classId) {
        for (int number = 1; number <= 4; number++) {
            if (id(school, "class", String.valueOf(number)).equals(classId)) return number;
        }
        throw error(409, "班级不在已核验的课表范围内");
    }
    boolean permitsClass(long school, String classId) {
        return pilotClass == 0 || id(school, "class", String.valueOf(pilotClass)).equals(classId);
    }
    public Map<String,Object> status(long actor){
        if(!enabled)return Map.of("enabled",false);
        long school=principal(actor,false);
        boolean admin="ADMIN".equals(db.queryForObject("SELECT role FROM users WHERE id=?",String.class,actor));
        if(!admin)return Map.of("enabled",true,"message","名单仅在身份、任课与选课范围审核后开放；姓名相同不授予权限。");
        return Map.of("enabled",true,"pending",db.queryForObject("SELECT COUNT(*) FROM teaching_intake_candidates WHERE school_id=? AND published_course_id IS NULL",Integer.class,school),"published",db.queryForObject("SELECT COUNT(*) FROM teaching_intake_candidates WHERE school_id=? AND published_course_id IS NOT NULL",Integer.class,school),"sourceVerified",db.queryForObject("SELECT COUNT(*) FROM teaching_intake_source_checks x JOIN teaching_intake_candidates c ON c.id=x.candidate_id AND c.school_id=x.school_id WHERE x.school_id=? AND c.course NOT LIKE '%体育%'",Integer.class,school),"active",db.queryForObject("SELECT COUNT(*) FROM teaching_intake_memberships WHERE school_id=? AND status='active'",Integer.class,school));
    }
    @Transactional public Map<String,Object> ingest(long actor,Intake input){
        long school=principal(actor,true);
        // Serialize intake and publication in this school without adding authorization state.
        db.queryForList("SELECT id FROM users WHERE school_id=? AND role='ADMIN' ORDER BY id FOR UPDATE",school);
        if(input==null||input.students==null||input.candidates==null||input.students.size()>300||input.candidates.size()>250)throw error(400,"每批最多300名学生和250条安排");
        var numbers=new HashSet<String>();
        for(var s:input.students){
            classNumber(s.classNumber);String number=text(s.number,40),name=text(s.name,100);
            TeachingAcademicIdentifiers.requireStudentNumber(number);
            if(!numbers.add(number)||!Set.of("active","transfer_out").contains(s.status))throw error(400,"学号重复或成员状态无效");
            String clazz=id(school,"class",String.valueOf(s.classNumber));
            if(db.queryForObject("SELECT COUNT(*) FROM teaching_classes WHERE id=?",Integer.class,clazz)==0)
                db.update("INSERT INTO teaching_classes(id,school_id,college,name,request_hash) VALUES(?,?,?,?,?)",clazz,school,"中德","25物联网工程(本)"+s.classNumber+"班",id(school,"class-hash",clazz));
            var old=db.queryForList("SELECT id,name,class_id FROM teaching_students WHERE school_id=? AND student_number=?",school,number);
            String student=id(school,"student",number);
            if(old.isEmpty())db.update("INSERT INTO teaching_students(id,school_id,class_id,student_number,name,user_id) VALUES(?,?,?,?,?,NULL)",student,school,clazz,number,name);
            else {student=(String)old.get(0).get("id");if(!name.equals(old.get(0).get("name"))||!clazz.equals(old.get(0).get("class_id")))throw error(409,"学籍变化需单独审核，未覆盖原记录");}
            if(db.queryForObject("SELECT COUNT(*) FROM teaching_intake_memberships WHERE school_id=? AND student_id=? AND class_id=?",Integer.class,school,student,clazz)==0)
                db.update("INSERT INTO teaching_intake_memberships(school_id,student_id,class_id,status) VALUES(?,?,?,?)",school,student,clazz,s.status);
            if("transfer_out".equals(s.status)){
                db.update("UPDATE teaching_intake_memberships SET status='transfer_out' WHERE school_id=? AND student_id=? AND class_id=?",school,student,clazz);
                // Preserve historical evidence; future roster withdrawal uses the existing audited service.
                var courses=db.queryForList("SELECT course_id FROM teaching_course_members WHERE school_id=? AND student_id=? AND active=TRUE",String.class,school,student);
                for(String course:courses){var roster=teaching.courseRoster(actor,course);teaching.withdrawMember(actor,course,student,new TeachingService.WithdrawInput(roster.revision(),"已核验转出原班，保留学籍"));}
            }
        }
        for(var c:input.candidates){
            classNumber(c.classNumber);text(c.key,100);text(c.course,100);text(c.code,80);text(c.teacherLabel,100);text(c.room,100);weeks(c.weeks);
            if(c.weekday<1||c.weekday>7||c.firstPeriod<1||c.lastPeriod<c.firstPeriod||c.lastPeriod>16)throw error(400,"节次无效");
            String staff=id(school,"teacher-label",c.teacherLabel);
            if(db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates WHERE id=?",Integer.class,staff)==0)db.update("INSERT INTO teaching_staff_candidates(id,school_id,label,kind) VALUES(?,?,?,'TEACHER')",staff,school,c.teacherLabel);
            String key=id(school,"candidate",c.key),clazz=id(school,"class",String.valueOf(c.classNumber));
            if(db.queryForObject("SELECT COUNT(*) FROM teaching_classes WHERE school_id=? AND id=?",Integer.class,school,clazz)!=1)throw error(400,"需先导入班级名单");
            // Candidate scope is a source association only; it grants no account access.
            if(db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidate_scopes WHERE candidate_id=? AND class_id=?",Integer.class,staff,clazz)==0)
                db.update("INSERT INTO teaching_staff_candidate_scopes(candidate_id,school_id,class_id) VALUES(?,?,?)",staff,school,clazz);
            var rows=db.queryForList("SELECT course,teaching_code,teacher_label,weekday,first_period,last_period,weeks,room,class_id FROM teaching_intake_candidates WHERE id=? AND school_id=?",key,school);
            if(!rows.isEmpty()){
                var r=rows.get(0);
                if(!c.course.equals(r.get("course"))||!c.code.equals(r.get("teaching_code"))||!c.teacherLabel.equals(r.get("teacher_label"))||c.weekday!=((Number)r.get("weekday")).intValue()||c.firstPeriod!=((Number)r.get("first_period")).intValue()||c.lastPeriod!=((Number)r.get("last_period")).intValue()||!c.weeks.equals(r.get("weeks"))||!c.room.equals(r.get("room"))||!clazz.equals(r.get("class_id")))throw error(409,"候选已变化，需以新来源复核");
            } else db.update("INSERT INTO teaching_intake_candidates(id,school_id,class_id,course,teaching_code,teacher_label,weekday,first_period,last_period,weeks,room) VALUES(?,?,?,?,?,?,?,?,?,?,?)",key,school,clazz,c.course,c.code,c.teacherLabel,c.weekday,c.firstPeriod,c.lastPeriod,c.weeks,c.room);
        }
        String counselor=id(school,"counselor-label","白荣");
        if(db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates WHERE id=?",Integer.class,counselor)==0)db.update("INSERT INTO teaching_staff_candidates(id,school_id,label,kind) VALUES(?,?,?,'COUNSELOR')",counselor,school,"白荣");
        for(int n=1;n<=4;n++){String clazz=id(school,"class",String.valueOf(n));if(db.queryForObject("SELECT COUNT(*) FROM teaching_classes WHERE id=? AND school_id=?",Integer.class,clazz,school)>0&&db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidate_scopes WHERE candidate_id=? AND class_id=?",Integer.class,counselor,clazz)==0)db.update("INSERT INTO teaching_staff_candidate_scopes(candidate_id,school_id,class_id) VALUES(?,?,?)",counselor,school,clazz);}
        return status(actor);
    }
    static List<Integer> weeks(String value){
        text(value,100);var weeks=new TreeSet<Integer>();
        if(!value.matches("\\d{1,2}(?:-\\d{1,2})?(?:[,，]\\d{1,2}(?:-\\d{1,2})?)*"))throw error(400,"周次格式无效");
        for(String part:value.split("[,，]")){var a=part.split("-");int first=Integer.parseInt(a[0]),last=Integer.parseInt(a[a.length-1]);if(first<1||last<first||last>30)throw error(400,"周次超出范围");for(int w=first;w<=last;w++)weeks.add(w);}
        return List.copyOf(weeks);
    }
    private static List<Map<String,Object>> normalize(List<Map<String,Object>> rows){return rows.stream().map(row->{Map<String,Object> result=new LinkedHashMap<>();row.forEach((k,v)->result.put(k.toLowerCase(Locale.ROOT),v));return result;}).toList();}
    public List<Map<String,Object>> candidates(long actor){long school=principal(actor,true);return normalize(db.queryForList("SELECT c.*,b.name AS class_name,t.teacher_id AS teacher_user_id,u.username AS teacher_username,r.evidence_ref,x.checked_at AS source_checked_at,x.evidence_ref AS source_evidence FROM teaching_intake_candidates c JOIN teaching_classes b ON b.id=c.class_id AND b.school_id=c.school_id LEFT JOIN teaching_courses t ON t.id=c.published_course_id AND t.school_id=c.school_id LEFT JOIN users u ON u.id=t.teacher_id AND u.school_id=c.school_id LEFT JOIN teaching_intake_reviews r ON r.candidate_id=c.id AND r.school_id=c.school_id LEFT JOIN teaching_intake_source_checks x ON x.candidate_id=c.id AND x.school_id=c.school_id WHERE c.school_id=? ORDER BY b.name,c.weekday,c.first_period,c.id LIMIT 250",school));}
    private List<Map<String,Object>> joint(long school,String candidate){return db.queryForList("SELECT c.* FROM teaching_intake_candidates a JOIN teaching_intake_candidates c ON c.school_id=a.school_id AND c.teaching_code=a.teaching_code AND c.course=a.course AND c.teacher_label=a.teacher_label AND c.weekday=a.weekday AND c.first_period=a.first_period AND c.last_period=a.last_period AND c.weeks=a.weeks AND c.room=a.room WHERE a.id=? AND a.school_id=? ORDER BY c.id",candidate,school);}
    public List<Map<String,Object>> members(long actor,String candidate){long school=principal(actor,true);var result=new ArrayList<Map<String,Object>>();for(var c:joint(school,candidate))result.addAll(normalize(db.queryForList("SELECT s.id,s.student_number,s.name,s.user_id AS bound_user_id,u.username AS bound_username,m.status,b.name AS class_name FROM teaching_intake_memberships m JOIN teaching_students s ON s.id=m.student_id AND s.school_id=m.school_id JOIN teaching_classes b ON b.id=m.class_id AND b.school_id=m.school_id LEFT JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id WHERE m.class_id=? AND m.school_id=? ORDER BY s.student_number",c.get("class_id"),school)));return result;}
    @Transactional public String publish(long actor,String key,Approval a){
        long school=principal(actor,true);db.queryForList("SELECT id FROM users WHERE school_id=? AND role='ADMIN' ORDER BY id FOR UPDATE",school);
        if(a==null||!a.enrollmentConfirmed||a.studentIds==null||a.studentIds.isEmpty()||a.studentIds.size()>300||new HashSet<>(a.studentIds).size()!=a.studentIds.size())throw error(400,"必须逐人核验教务选课名单");
        text(a.evidenceRef,200);text(a.semester,100);
        String employee=a.employeeNumber==null?"":a.employeeNumber.trim();
        if(!employee.isEmpty()){text(employee,50);if(employee.startsWith("ACCOUNT:"))throw error(400,"工号格式无效");}
        String identityKey=employee.isEmpty()?"ACCOUNT:"+a.teacherId:employee;
        if(employee.isEmpty()){
            var prior=db.queryForList("SELECT employee_number FROM teaching_verified_staff WHERE school_id=? AND user_id=?",String.class,school,a.teacherId);
            if(prior.size()==1)identityKey=prior.get(0);
        }
        if(actor==a.teacherId||!identities.enabled())throw error(403,"需独立管理员及已开启的身份核验");
        identities.requireApproved(a.teacherId,"TEACHER");
        if(db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND school_id=? AND status=1",Integer.class,a.teacherId,school)!=1)throw error(403,"教师不在本校");
        var rows=db.queryForList("SELECT * FROM teaching_intake_candidates WHERE id=? AND school_id=? FOR UPDATE",key,school);if(rows.isEmpty())throw error(404,"候选不存在");var c=rows.get(0);
        if(!"PENDING".equals(c.get("status")))throw error(409,"候选已发布，请到正式课次管理");
        if (!permitsClass(school, (String)c.get("class_id")))
            throw error(409, "当前任课发布仅限试点班，其他班保留资料关联");
        String mappedCourse = (String)c.get("published_course_id");
        var prepared = mappedCourse == null ? List.<Map<String,Object>>of() : db.queryForList(
                "SELECT p.course_id,t.teacher_id FROM teaching_source_publications p " +
                "JOIN teaching_courses t ON t.id=p.course_id AND t.school_id=p.school_id " +
                "WHERE p.course_id=? AND p.school_id=? FOR UPDATE", mappedCourse, school);
        if (mappedCourse != null && prepared.size() != 1)
            throw error(409, "课次与核验来源不一致，请重新核对");
        // One formal offering can represent several source rows with the same verified arrangement.
        var group = joint(school, key).stream()
                .filter(row -> mappedCourse == null || mappedCourse.equals(row.get("published_course_id")))
                .filter(row -> permitsClass(school, (String)row.get("class_id")))
                .toList();
        if (mappedCourse != null && db.queryForObject(
                "SELECT COUNT(*) FROM teaching_intake_candidates WHERE school_id=? AND published_course_id=?",
                Integer.class, school, mappedCourse) != group.size())
            throw error(409, "已发布课次的班级范围与来源不一致，请重新核对");
        if(group.size()>1&&!a.jointClassConfirmed)throw error(400,"同教学班代码有合班候选，请核验全部班级范围后确认合班");
        if(group.stream().anyMatch(row->!"PENDING".equals(row.get("status")) || !Objects.equals(mappedCourse,row.get("published_course_id"))))throw error(409,"合班候选已发布，请刷新");
        var allowed=new HashSet<String>();for(var row:group)allowed.addAll(db.queryForList("SELECT student_id FROM teaching_intake_memberships WHERE school_id=? AND class_id=? AND status='active'",String.class,school,row.get("class_id")));
        for(String student:a.studentIds)if(!allowed.contains(student))throw error(409,"名单含非活跃或合班范围外成员，请重新核验");
        var verified=db.queryForList("SELECT user_id,employee_number FROM teaching_verified_staff WHERE school_id=? AND (user_id=? OR employee_number=?)",school,a.teacherId,identityKey);
        if(!verified.isEmpty()&&(verified.size()!=1||((Number)verified.get(0).get("user_id")).longValue()!=a.teacherId||!identityKey.equals(verified.get(0).get("employee_number"))))throw error(409,"核验身份或账号已绑定其他身份");
        String[] bells=ZhongdeBellSchedule.times(((Number)c.get("first_period")).intValue(),((Number)c.get("last_period")).intValue(),a.practiceWeekConfirmed,a.continuousPractice);
        if(a.firstMonday==null||a.startTime==null||a.endTime==null)throw error(400,"需核验首周及作息时间");
        if(!ZhongdeBellSchedule.FIRST_MONDAY.equals(a.firstMonday)||!bells[0].equals(a.startTime)||!bells[1].equals(a.endTime))throw error(400,"请使用已核验的2026-09-07首周和学校作息，调课须另行审核");
        String courseId=prepared.isEmpty()?id(school,"published",key):(String)prepared.get(0).get("course_id");
        var course=new TeachingService.CourseInput(courseId,(String)c.get("class_id"),a.teacherId,(String)c.get("course"),a.semester,a.firstMonday,((Number)c.get("weekday")).intValue(),a.startTime,a.endTime,weeks((String)c.get("weeks")),(String)c.get("room"));
        // Existing service validates dates, clock times, school identity, creates lessons, and enforces all attendance authorization.
        String groupName=String.join(" / ",group.stream().map(row->db.queryForObject("SELECT name FROM teaching_classes WHERE id=? AND school_id=?",String.class,row.get("class_id"),school)).distinct().sorted().toList());
        if(prepared.isEmpty())teaching.createRosterCourse(actor,new TeachingService.RosterCourseInput(course,groupName,a.studentIds));
        else {
            // Retain the published lesson IDs and historical attendance when the verified account is attached.
            if(prepared.get(0).get("teacher_id")!=null||!ZhongdeBellSchedule.TERM.equals(a.semester)||!courseId.equals(c.get("published_course_id")))throw error(409,"已发布课次的身份或学期发生变化，请核对");
            var captured=new HashSet<>(db.queryForList("SELECT student_id FROM teaching_course_members WHERE course_id=? AND school_id=? AND active=TRUE",String.class,courseId,school));
            if(!captured.equals(new HashSet<>(a.studentIds)))throw error(409,"已发布名单不能在绑定任课时改写，请使用学籍变更");
            if(db.update("UPDATE teaching_courses SET teacher_id=? WHERE id=? AND school_id=? AND teacher_id IS NULL",a.teacherId,courseId,school)!=1)throw error(409,"任课身份已变化，请刷新");
        }
        verifyPublicationSchedule(school, courseId, a.teacherId, !prepared.isEmpty());
        if(verified.isEmpty())db.update("INSERT INTO teaching_verified_staff VALUES(?,?,?,?,?)",school,a.teacherId,identityKey,actor,a.evidenceRef);
        for(var sibling:group){db.update("INSERT INTO teaching_intake_reviews VALUES(?,?,?,?,?,CURRENT_TIMESTAMP)",sibling.get("id"),school,actor,a.teacherId,a.evidenceRef);
        db.update("UPDATE teaching_intake_candidates SET status='PUBLISHED',published_course_id=? WHERE id=? AND school_id=?",courseId,sibling.get("id"),school);}
        return courseId;
    }

    private void verifyPublicationSchedule(long school, String courseId, long teacher, boolean prepared) {
        String sharedStudents = """
                EXISTS(SELECT 1 FROM teaching_course_members x JOIN teaching_course_members y
                       ON y.student_id=x.student_id AND y.school_id=x.school_id
                       WHERE x.course_id=a.course_id AND y.course_id=b.course_id AND x.active=TRUE AND y.active=TRUE)
                """;
        String verifiedOfferings = prepared ? """
                LEFT JOIN teaching_source_publications pa ON pa.course_id=a.course_id AND pa.school_id=a.school_id
                LEFT JOIN teaching_intake_candidates ia ON ia.id=pa.candidate_id AND ia.school_id=a.school_id
                LEFT JOIN teaching_intake_source_checks sa ON sa.candidate_id=ia.id AND sa.school_id=a.school_id
                LEFT JOIN teaching_source_publications pb ON pb.course_id=b.course_id AND pb.school_id=b.school_id
                LEFT JOIN teaching_intake_candidates ib ON ib.id=pb.candidate_id AND ib.school_id=b.school_id
                LEFT JOIN teaching_intake_source_checks sb ON sb.candidate_id=ib.id AND sb.school_id=b.school_id
                """ : "";
        String sameOffering = prepared ? """
                sa.candidate_id IS NOT NULL AND sb.candidate_id IS NOT NULL
                AND ia.teaching_code=ib.teaching_code AND ia.teacher_label=ib.teacher_label
                AND ia.course=ac.name AND ib.course=bc.name AND ac.name=bc.name
                AND ia.room=ac.room AND ib.room=bc.room AND ac.room=bc.room
                """ : "FALSE";
        var conflicts = db.query("""
                SELECT a.starts_at,a.ends_at,b.starts_at,b.ends_at,
                """ + sharedStudents + " AS shared_students, (" + sameOffering + ") AS same_offering " + """
                FROM teaching_lessons a
                JOIN teaching_lessons b ON b.school_id=a.school_id AND b.course_id<>a.course_id
                  AND b.cancelled=FALSE AND a.starts_at<b.ends_at AND b.starts_at<a.ends_at
                JOIN teaching_courses ac ON ac.id=a.course_id
                JOIN teaching_courses bc ON bc.id=b.course_id
                """ + verifiedOfferings + """
                WHERE a.school_id=? AND a.course_id=? AND a.cancelled=FALSE AND (bc.teacher_id=? OR
                """ + sharedStudents + ")", (row, index) -> row.getBoolean("shared_students") || !row.getBoolean("same_offering")
                || !RollCallSegments.sameTeachingWindow(school, row.getTimestamp(1).toInstant(), row.getTimestamp(2).toInstant(),
                row.getTimestamp(3).toInstant(), row.getTimestamp(4).toInstant()),
                school, courseId, teacher);
        if (conflicts.contains(Boolean.TRUE))
            throw error(409, "任课安排仍有时间冲突，账号尚未激活。请管理员在考勤管理中核对课次");
    }
}
