package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** A single decision for an inclusive calendar range; per-lesson facts retain their original audit trail. */
@Service
public class DayLeaveService {
    public static final int MAX_COUNSELOR_LEAVE_DAYS = 3;
    public static final int MAX_REQUEST_DAYS = 366;

    private final JdbcTemplate db;
    private final TeachingService teaching;
    private final Clock clock;
    private final LeaveAttachments attachments;
    @Autowired public DayLeaveService(JdbcTemplate db,TeachingService teaching){this(db,teaching,Clock.systemUTC());}
    public DayLeaveService(JdbcTemplate db,TeachingService teaching,Clock clock){this.db=db;this.teaching=teaching;this.clock=clock;this.attachments=new LeaveAttachments(db);}
    public record Draft(String requestId,LocalDate from,LocalDate to,String leaveType,String reason,String fingerprint) {}
    public record Decision(int revision,boolean approved,String response,String view) {}
    public record Cancel(String requestId,String reason) {}
    public record Lesson(String id,String course,Instant startsAt,Instant endsAt,int revision,String status) {}
    public record Preview(LocalDate from,LocalDate to,int days,String approvalRole,List<Lesson> lessons,int endedLessons,String fingerprint) {}
    public record Application(String id,String studentName,String studentNumber,String className,LocalDate from,LocalDate to,
            int days,String approvalRole,String leaveType,String reason,String kind,String parentId,String status,int revision,
            String response,Instant createdAt,Instant reviewedAt,int lessons,int synchronizedLessons,int closedLessons,
            boolean canReview,boolean canWithdraw,boolean canCancel,boolean canApprove) {}
    public record Page(List<Application> items,int page,int size,int total,int totalPages,int pendingTotal) {}
    private record Student(long school,String id,String classId) {}
    private static ResponseStatusException fail(int code,String message){return new ResponseStatusException(HttpStatus.valueOf(code),message);}
    private static void id(String value){try{if(value==null||!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException();}catch(Exception e){throw fail(400,"申请编号无效");}}
    private static String reason(String value){if(value==null||value.isBlank()||value.length()>300||value.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'))throw fail(400,"请填写300字以内的原因");return value.strip();}
    private void ready(){if(!DatabaseTables.exists(db,"teaching_day_leave_applications")||!LeaveTypes.ready(db))throw fail(503,"按天请假正在更新，请稍后重试");}
    private long school(long user,String view){
        ready();if("ADMIN".equals(view)){
            if(db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND role='ADMIN' AND status=1",Integer.class,user)!=1)throw fail(403,"需要管理员身份");
        }else if(!teaching.access(user).views().contains(view))throw fail(403,"当前身份没有此考勤权限");
        var rows=db.queryForList("SELECT school_id FROM users WHERE id=? AND status=1",Long.class,user);
        if(rows.size()!=1)throw fail(403,"请重新登录");return rows.get(0);
    }
    private Student student(long user,boolean lock){
        long school=school(user,"STUDENT");
        var rows=db.query("SELECT id,class_id FROM teaching_students WHERE school_id=? AND user_id=?"+(lock?" FOR UPDATE":""),
                (r,n)->new Student(school,r.getString(1),r.getString(2)),school,user);
        if(rows.size()!=1)throw fail(409,"请先关联本人学籍");
        teaching.requireActiveIntakeMember(school,rows.get(0).id());return rows.get(0);
    }
    private int days(LocalDate from,LocalDate to){
        if(from==null||to==null||from.getYear()<2000||to.getYear()>2100||to.isBefore(from)||ChronoUnit.DAYS.between(from,to)>=MAX_REQUEST_DAYS)
            throw fail(400,"请选择有效请假日期，一次最多"+MAX_REQUEST_DAYS+"天");
        return Math.toIntExact(ChronoUnit.DAYS.between(from,to))+1;
    }
    private List<Lesson> lessons(long user,Student s,LocalDate from,LocalDate to){
        var rows=db.query("SELECT l.id,c.name,l.starts_at,l.ends_at,l.revision,a.status FROM teaching_attendance a"
                +" JOIN teaching_lessons l ON l.id=a.lesson_id JOIN teaching_courses c ON c.id=l.course_id AND c.school_id=l.school_id"
                +" WHERE l.school_id=? AND a.student_id=? AND l.cancelled=FALSE AND l.starts_at>=? AND l.starts_at<?"
                +(teaching.rostersEnabled()?" AND EXISTS(SELECT 1 FROM teaching_attendance_scopes rs WHERE rs.lesson_id=l.id AND rs.student_id=a.student_id AND rs.school_id=l.school_id AND rs.withdrawn=FALSE)":"")
                +" ORDER BY l.course_id,l.starts_at,l.id LIMIT 1001",
                (r,n)->new Lesson(r.getString(1),r.getString(2),r.getTimestamp(3).toInstant(),r.getTimestamp(4).toInstant(),r.getInt(5),r.getString(6)),
                s.school(),s.id(),Timestamp.from(from.atStartOfDay(TeachingService.ZONE).toInstant()),Timestamp.from(to.plusDays(1).atStartOfDay(TeachingService.ZONE).toInstant()));
        if(rows.size()>1000)throw fail(400,"课程过多，请缩短请假日期");
        return rows;
    }
    private void requireApprover(Student s,long requester,String role){
        var ids=db.queryForList("SELECT DISTINCT g.user_id FROM teaching_grants g JOIN users u ON u.id=g.user_id AND u.school_id=g.school_id AND u.status=1"
                +" JOIN teaching_classes b ON b.school_id=g.school_id WHERE b.id=? AND b.school_id=? AND g.view_role=? AND "
                +("COUNSELOR".equals(role)?"g.scope_key=b.id":TeachingSecretaryScope.matches("b.college","b.id")),Long.class,s.classId(),s.school(),role);
        if(ids.stream().filter(value->value!=requester).noneMatch(value->teaching.access(value).views().contains(role)))throw fail(409,"所属班级尚未关联可审批的"+(role.equals("COUNSELOR")?"辅导员":"书记")+"，请联系管理员");
    }
    private Preview preview(long user,Student s,LocalDate from,LocalDate to){
        int days=days(from,to);if(from.isBefore(LocalDate.now(clock.withZone(TeachingService.ZONE))))throw fail(400,"不能补请过去日期；已结束课程需管理员审计纠错");
        String role=days<=MAX_COUNSELOR_LEAVE_DAYS?"COUNSELOR":"SECRETARY";requireApprover(s,user,role);
        var all=lessons(user,s,from,to);var active=all.stream().filter(l->clock.instant().isBefore(l.endsAt())).toList();
        String source=s.id()+":"+s.classId()+":"+from+":"+to+":"+role+":"+active;
        try{return new Preview(from,to,days,role,active,all.size()-active.size(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8))));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Preview preview(long user,LocalDate from,LocalDate to){return preview(user,student(user,false),from,to);}
    @Transactional(timeout=15,isolation=Isolation.READ_COMMITTED)
    public Application submit(long user,Draft input){
        return submit(user,input,List.of());
    }
    @Transactional(timeout=15,isolation=Isolation.READ_COMMITTED)
    public Application submit(long user,Draft input,List<MultipartFile> files){
        if(input==null)throw fail(400,"请填写请假日期");id(input.requestId());String reason=reason(input.reason());
        if(!Set.of("PERSONAL","OFFICIAL","SICK").contains(Objects.toString(input.leaveType(),"")))throw fail(400,"请选择事假、公假或病假");
        var s=student(user,true);
        var prior=db.queryForList("SELECT * FROM teaching_day_leave_applications WHERE id=?",input.requestId());
        if(!prior.isEmpty()){
            var row=prior.get(0);
            if(((Number)row.get("requester_id")).longValue()!=user||!"LEAVE".equals(row.get("request_kind"))||!Objects.equals(row.get("reason"),reason)||!Objects.equals(row.get("leave_type"),input.leaveType())
                    ||!Objects.equals(((java.sql.Date)row.get("from_date")).toLocalDate(),input.from())||!Objects.equals(((java.sql.Date)row.get("to_date")).toLocalDate(),input.to()))throw fail(409,"申请编号已使用，请刷新");
            attachments.requireSame(LeaveAttachments.Parent.DAY,input.requestId(),files);
            return receipt(user,"STUDENT",input.requestId());
        }
        var p=preview(user,s,input.from(),input.to());
        if(!p.fingerprint().equals(input.fingerprint()))throw fail(409,"课程已变化，请重新预览后提交");
        if(db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_applications WHERE school_id=? AND student_id=? AND request_kind='LEAVE' AND status IN ('PENDING','APPROVED') AND from_date<=? AND to_date>=?",Integer.class,s.school(),s.id(),java.sql.Date.valueOf(input.to()),java.sql.Date.valueOf(input.from()))>0)throw fail(409,"这段日期已有请假，请查看原申请或先销假");
        for(var l:p.lessons()){
            var t=teaching.correctionTarget(user,"STUDENT",l.id(),null,true);
            if(t.lesson().revision()!=l.revision()||t.lesson().cancelled()||!clock.instant().isBefore(t.lesson().endsAt()))throw fail(409,"课程已变化，请重新预览");
            if(db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests WHERE school_id=? AND lesson_id=? AND student_id=? AND (pending_slot=1 OR (request_kind IN ('LEAVE','LEAVE_APPEAL') AND status='APPROVED'))",Integer.class,s.school(),l.id(),s.id())>0)throw fail(409,"覆盖课程已有请假或更正申请，请先处理原申请");
        }
        var evidence=LeaveAttachments.read(files);
        db.update("INSERT INTO teaching_day_leave_applications(id,school_id,student_id,requester_id,class_id,from_date,to_date,days,approval_role,leave_type,reason,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                input.requestId(),s.school(),s.id(),user,s.classId(),java.sql.Date.valueOf(p.from()),java.sql.Date.valueOf(p.to()),p.days(),p.approvalRole(),input.leaveType(),reason,Timestamp.from(clock.instant()));
        attachments.insert(LeaveAttachments.Parent.DAY,input.requestId(),user,evidence);
        for(var l:p.lessons()){
            String rid=UUID.nameUUIDFromBytes((input.requestId()+":"+l.id()).getBytes(StandardCharsets.UTF_8)).toString();
            db.update("INSERT INTO teaching_attendance_requests(id,school_id,lesson_id,student_id,requester_id,observed_revision,old_status,requested_status,reason,created_at,request_kind,leave_type) VALUES(?,?,?,?,?,?,?,'EXCUSED',?,?,'LEAVE',?)",
                    rid,s.school(),l.id(),s.id(),user,l.revision(),l.status(),reason,Timestamp.from(clock.instant()),input.leaveType());
            db.update("INSERT INTO teaching_day_leave_lessons(application_id,lesson_id,request_id) VALUES(?,?,?)",input.requestId(),l.id(),rid);
        }
        return receipt(user,"STUDENT",input.requestId());
    }
    private String scope(long user,String view,List<Object> args){
        long school=school(user,view);args.add(school);
        String where=" WHERE d.school_id=?";
        switch(view){
            case "STUDENT" -> {where+=" AND d.requester_id=? AND s.user_id=?";args.add(user);args.add(user);}
            case "COUNSELOR","SECRETARY" -> {where+=" AND "+TeachingService.leaveClassGrant(view,"b");args.add(user);}
            case "TEACHER" -> {where+=" AND EXISTS(SELECT 1 FROM teaching_day_leave_lessons dl JOIN teaching_lessons l ON l.id=dl.lesson_id AND l.school_id=d.school_id JOIN teaching_courses c ON c.id=l.course_id AND c.school_id=l.school_id WHERE dl.application_id=d.id AND c.teacher_id=?)";args.add(user);}
            case "ADMIN" -> { }
            default -> throw fail(403,"没有此请假视图");
        }return where;
    }
    static String applicationJoins(String view) {
        String classId=TeachingService.isLeaveApproverView(view)?"s.class_id":"d.class_id";
        return " FROM teaching_day_leave_applications d JOIN teaching_students s ON s.id=d.student_id AND s.school_id=d.school_id"
                +" JOIN teaching_classes b ON b.id="+classId+" AND b.school_id=d.school_id";
    }
    private static final String SELECT="SELECT d.*,s.name AS student_name,s.student_number,b.name AS class_name";
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Application receipt(long user,String view,String id){
        return item(user,view,applicationRow(user,view,id));
    }
    private Map<String,Object> applicationRow(long user,String view,String id){
        id(id);var args=new ArrayList<Object>();String where=scope(user,view,args);args.add(id);
        var rows=db.queryForList(SELECT+applicationJoins(view)+where+" AND d.id=?",args.toArray());
        if(rows.isEmpty())throw fail(404,"申请不存在或不在你的范围内");
        return rows.get(0);
    }
    private void requireAttachmentAccess(long user,String view,String id){
        if(!Set.of("STUDENT","COUNSELOR","SECRETARY").contains(view))throw fail(403,"当前身份没有查看请假材料的权限");
        var application=receipt(user,view,id);
        if(!"LEAVE".equals(application.kind())||(!"STUDENT".equals(view)&&!view.equals(application.approvalRole()))) {
            throw fail(404,"未找到可查看的请假材料");
        }
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<LeaveAttachments.Info> listAttachments(long user,String view,String id){
        requireAttachmentAccess(user,view,id);
        return attachments.list(LeaveAttachments.Parent.DAY,id);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public LeaveAttachments.Download downloadAttachment(long user,String view,String id,String fileId){
        requireAttachmentAccess(user,view,id);
        return attachments.download(LeaveAttachments.Parent.DAY,id,fileId);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page page(long user,String view,String state,int page){
        if(!Set.of("ALL","PENDING","APPROVED").contains(Objects.toString(state,""))||page<0||page>100000)throw fail(400,"申请筛选无效");
        var args=new ArrayList<Object>();String where=scope(user,view,args);
        String joins=applicationJoins(view);
        String pending=" AND d.status='PENDING'"+(Set.of("COUNSELOR","SECRETARY").contains(view)?" AND d.approval_role='"+view+"'":"");
        int pendingTotal=db.queryForObject("SELECT COUNT(*)"+joins+where+pending,Integer.class,args.toArray());
        where+=state.equals("PENDING")?pending:state.equals("APPROVED")?" AND d.status='APPROVED'":"";
        int total=db.queryForObject("SELECT COUNT(*)"+joins+where,Integer.class,args.toArray()),pages=(total+19)/20;
        if(page>0&&page>=pages)throw fail(400,"申请列表已变化，请返回第一页");args.add(20);args.add(page*20);
        var rows=db.queryForList(SELECT+joins+where+" ORDER BY CASE WHEN d.status='PENDING' THEN 0 ELSE 1 END,d.created_at DESC,d.id LIMIT ? OFFSET ?",args.toArray());
        return new Page(rows.stream().map(r->item(user,view,r)).toList(),page,20,total,pages,pendingTotal);
    }
    private Application item(long user,String view,Map<String,Object> r){
        String id=(String)r.get("id"),role=(String)r.get("approval_role"),status=(String)r.get("status");
        boolean own=((Number)r.get("requester_id")).longValue()==user;
        String enrolled=teaching.rostersEnabled()?"COALESCE(member_scope.withdrawn,FALSE)=FALSE":"TRUE";
        var counts=db.queryForMap("""
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN r.status='APPROVED' THEN 1 ELSE 0 END),0) AS synced,
                       COALESCE(SUM(CASE WHEN r.status='CLOSED' THEN 1 ELSE 0 END),0) AS closed,
                       COALESCE(SUM(CASE WHEN %s THEN 1 ELSE 0 END),0) AS enrolled,
                       COALESCE(SUM(CASE WHEN %s AND r.status='PENDING' AND l.cancelled=FALSE AND l.ends_at>?
                                         THEN 1 ELSE 0 END),0) AS eligible
                """.formatted(enrolled,enrolled)+linkedLessonsFrom()+" WHERE x.application_id=?",
                Timestamp.from(clock.instant()),id);
        boolean reviewer=role.equals(view)&&!own;
        boolean activeDate=!((java.sql.Date)r.get("to_date")).toLocalDate().isBefore(LocalDate.now(clock.withZone(TeachingService.ZONE)));
        int unlinked=0;
        if(activeDate&&"PENDING".equals(status)&&"LEAVE_CANCEL".equals(r.get("request_kind"))&&r.get("parent_id")!=null){
            unlinked=db.queryForObject("SELECT COUNT(*)"+linkedLessonsFrom()+unlinkedCancellationFilter(),
                    Integer.class,r.get("parent_id"),r.get("school_id"),r.get("student_id"),Timestamp.from(clock.instant()),id);
        }
        boolean eligible=((Number)counts.get("enrolled")).intValue()==0||((Number)counts.get("eligible")).intValue()>0||unlinked>0;
        boolean privateReason=own||reviewer;
        boolean canCancel=own&&"LEAVE".equals(r.get("request_kind"))&&"APPROVED".equals(status)
                &&!((java.sql.Date)r.get("to_date")).toLocalDate().isBefore(LocalDate.now(clock.withZone(TeachingService.ZONE)))
                &&db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_applications WHERE parent_id=? AND status='PENDING'",Integer.class,id)==0;
        return new Application(id,(String)r.get("student_name"),(String)r.get("student_number"),(String)r.get("class_name"),((java.sql.Date)r.get("from_date")).toLocalDate(),((java.sql.Date)r.get("to_date")).toLocalDate(),
                ((Number)r.get("days")).intValue(),role,(String)r.get("leave_type"),privateReason?(String)r.get("reason"):"",(String)r.get("request_kind"),(String)r.get("parent_id"),status,((Number)r.get("revision")).intValue(),
                privateReason?(String)r.get("response"):"",((Timestamp)r.get("created_at")).toInstant(),r.get("reviewed_at") instanceof Timestamp t?t.toInstant():null,
                ((Number)counts.get("total")).intValue()+unlinked,((Number)counts.get("synced")).intValue(),((Number)counts.get("closed")).intValue(),reviewer&&"PENDING".equals(status),own&&"PENDING".equals(status),canCancel,reviewer&&"PENDING".equals(status)&&activeDate&&eligible);
    }
    private record LinkedLesson(String lessonId,String courseId,String requestId,String studentId,String status,
                                Instant endsAt,boolean cancelled,boolean withdrawn) {}

    private String linkedLessonsFrom() {
        return """
                  FROM teaching_day_leave_lessons x
                  JOIN teaching_lessons l ON l.id=x.lesson_id
                  JOIN teaching_attendance_requests r ON r.id=x.request_id AND r.lesson_id=l.id AND r.school_id=l.school_id
                """+(teaching.rostersEnabled()?"""
                  LEFT JOIN teaching_attendance_scopes member_scope
                    ON member_scope.lesson_id=l.id AND member_scope.student_id=r.student_id AND member_scope.school_id=l.school_id
                """:"");
    }

    private List<LinkedLesson> linkedLessons(long school,String applicationId) {
        return readLinkedLessons(" WHERE x.application_id=? AND l.school_id=?",applicationId,school);
    }

    private String unlinkedCancellationFilter() {
        return " WHERE x.application_id=? AND l.school_id=? AND r.student_id=?"
                +" AND r.status='APPROVED' AND l.cancelled=FALSE AND l.ends_at>?"
                +(teaching.rostersEnabled()?" AND COALESCE(member_scope.withdrawn,FALSE)=FALSE":"")
                +" AND NOT EXISTS(SELECT 1 FROM teaching_day_leave_lessons cancellation"
                +" WHERE cancellation.application_id=? AND cancellation.lesson_id=l.id)";
    }

    private List<LinkedLesson> unlinkedCancellationLessons(DayLeaveProjection.Cancellation cancellation,String parentId) {
        return readLinkedLessons(unlinkedCancellationFilter(),parentId,cancellation.schoolId(),cancellation.studentId(),
                Timestamp.from(clock.instant()),cancellation.applicationId());
    }

    private List<LinkedLesson> readLinkedLessons(String filter,Object... args) {
        String withdrawn=teaching.rostersEnabled()?"member_scope.withdrawn":"FALSE";
        return db.query("SELECT l.id,l.course_id,r.id AS request_id,r.student_id,r.status,l.ends_at,l.cancelled,"
                +withdrawn+" AS withdrawn "+linkedLessonsFrom()+filter+" ORDER BY l.course_id,l.starts_at,l.id",
                (row,index)->new LinkedLesson(row.getString("id"),row.getString("course_id"),
                        row.getString("request_id"),row.getString("student_id"),row.getString("status"),
                        row.getTimestamp("ends_at").toInstant(),row.getBoolean("cancelled"),row.getBoolean("withdrawn")),args);
    }

    private Set<String> lockLinkedLessons(long school,List<LinkedLesson> lessons) {
        // Course changes lock roster and lesson before synchronizing or closing leave requests.
        Set<String> locked=new HashSet<>();
        for(var lesson:lessons.stream().sorted(Comparator.comparing(LinkedLesson::courseId)
                .thenComparing(LinkedLesson::lessonId)).toList()){
            if(locked.add(lesson.lessonId()))teaching.lockRosterAndLesson(school,lesson.courseId(),lesson.lessonId());
        }
        return locked;
    }

    private static void requireLockedLinks(Set<String> locked,List<LinkedLesson> lessons) {
        if(lessons.stream().anyMatch(lesson->!locked.contains(lesson.lessonId())))
            throw fail(409,"请假关联的课次已更新，请刷新后处理");
    }

    private void lockApplication(long school,String applicationId) {
        if(db.queryForList("SELECT id FROM teaching_day_leave_applications WHERE id=? AND school_id=? FOR UPDATE",
                String.class,applicationId,school).isEmpty())throw fail(404,"申请不存在");
    }

    @Transactional(timeout=15,isolation=Isolation.READ_COMMITTED)
    public Application review(long user,String id,Decision in){
        if(in==null||!TeachingService.isLeaveApproverView(in.view()))throw fail(403,"请假按天数交给所属辅导员或书记审批");
        String response=reason(in.response());
        var application=applicationRow(user,in.view(),id);
        long school=((Number)application.get("school_id")).longValue();
        String student=(String)application.get("student_id");
        boolean cancelling="LEAVE_CANCEL".equals(application.get("request_kind"));
        String parentId=cancelling?(String)application.get("parent_id"):null;
        var cancellation=cancelling?DayLeaveProjection.Cancellation.from(application):null;
        if(cancelling&&parentId==null)throw fail(409,"找不到原请假单，请联系管理员");
        db.queryForList("SELECT id FROM teaching_students WHERE id=? AND school_id=? FOR UPDATE",String.class,student,school);
        var coverage=new ArrayList<>(linkedLessons(school,id).stream().filter(link->"PENDING".equals(link.status())).toList());
        if(cancelling&&"PENDING".equals(application.get("status")))coverage.addAll(unlinkedCancellationLessons(cancellation,parentId));
        var locked=lockLinkedLessons(school,coverage);
        // Projection and cancellation review both lock the original before its cancellation.
        if(cancelling)lockApplication(school,parentId);
        lockApplication(school,id);
        var current=receipt(user,in.view(),id);String next=in.approved()?"APPROVED":"REJECTED";
        if(!"PENDING".equals(current.status())){
            Long reviewer=db.queryForObject("SELECT reviewer_id FROM teaching_day_leave_applications WHERE id=?",Long.class,id);
            if(next.equals(current.status())&&Objects.equals(reviewer,user)&&response.equals(current.response()))return current;
            throw fail(409,"申请已处理，请刷新");
        }
        if(!current.canReview())throw fail(403,"3天以内由所属辅导员审批，超过3天由书记审批；不能审批本人申请");
        if(in.revision()!=current.revision())throw fail(409,"申请版本已变化，请刷新");
        if(in.approved()&&current.to().isBefore(LocalDate.now(clock.withZone(TeachingService.ZONE))))throw fail(409,"请假日期已结束，不能补批覆盖考勤");
        if(cancelling){
            int original=db.queryForObject("""
                    SELECT COUNT(*) FROM teaching_day_leave_applications WHERE id=? AND school_id=? AND student_id=?
                      AND requester_id=? AND request_kind='LEAVE' AND status='APPROVED' AND approval_role=?
                    """,Integer.class,parentId,school,student,cancellation.requesterId(),current.approvalRole());
            if(original!=1)throw fail(409,"原请假状态已变化，请刷新后处理");
            var unlinked=unlinkedCancellationLessons(cancellation,parentId);
            requireLockedLinks(locked,unlinked);
            for(var lesson:unlinked){
                var target=teaching.primaryLeaveTarget(user,in.view(),lesson.lessonId(),student,false);
                if(!"EXCUSED".equals(target.entry().status()))throw fail(409,"原请假考勤已变化，请先核对");
                DayLeaveProjection.linkCancellation(db,cancellation,lesson.lessonId(),lesson.requestId(),
                        target.lesson().revision(),clock.instant());
            }
        }
        var links=linkedLessons(school,id);
        requireLockedLinks(locked,links.stream().filter(link->!"CLOSED".equals(link.status())).toList());
        int applied=0;
        for(var link:links){
            if(!student.equals(link.studentId()))throw fail(503,"请假关联学籍不一致，请管理员核对");
            if("CLOSED".equals(link.status()))continue;
            String lesson=link.lessonId(),rid=link.requestId();
            String childState=db.queryForObject("SELECT status FROM teaching_attendance_requests WHERE id=? FOR UPDATE",String.class,rid);
            if("CLOSED".equals(childState))continue;
            if(!"PENDING".equals(childState))throw fail(409,"课程申请已变化，请重新核对");
            if(link.withdrawn()){
                db.update("UPDATE teaching_attendance_requests SET status='CLOSED',pending_slot=NULL,response=?,reviewed_at=? WHERE id=?",
                        "学生已退出本课次，考勤未修改",Timestamp.from(clock.instant()),rid);
                continue;
            }
            var target=teaching.primaryLeaveTarget(user,in.view(),lesson,link.studentId(),false);
            boolean closed=target.lesson().cancelled()||!clock.instant().isBefore(target.lesson().endsAt());
            String childStatus=in.approved()?(closed?"CLOSED":"APPROVED"):"REJECTED";
            if(in.approved()&&!closed){
                if(cancelling){
                    var parents=db.queryForList("SELECT parent_leave_id FROM teaching_attendance_requests WHERE id=?",String.class,rid);
                    if(!"EXCUSED".equals(target.entry().status())||parents.size()!=1||db.update("""
                            UPDATE teaching_attendance_requests SET status='CANCELLED'
                             WHERE id=? AND school_id=? AND lesson_id=? AND student_id=? AND status='APPROVED' AND request_kind='LEAVE'
                               AND id IN (SELECT request_id FROM teaching_day_leave_lessons WHERE application_id=? AND lesson_id=?)
                            """,parents.get(0),school,lesson,student,parentId,lesson)!=1)
                        throw fail(409,"原请假考勤已变化，请联系管理员核对");
                    teaching.reopenAfterLeaveCancellation(user,target,response);
                }else teaching.approveLeave(user,target,target.lesson().revision(),target.entry().status(),response);
                applied++;
            }
            db.update("UPDATE teaching_attendance_requests SET status=?,pending_slot=NULL,reviewer_id=?,response=?,reviewed_at=? WHERE id=? AND status='PENDING'",
                    childStatus,user,closed&&in.approved()?"课程已结束或取消，考勤未修改":response,Timestamp.from(clock.instant()),rid);
        }
        if(in.approved()&&applied==0&&links.stream().anyMatch(link->!link.withdrawn()))
            throw fail(409,"覆盖课程均已结束或取消，不能补批覆盖；可驳回申请或联系管理员纠错");
        db.update("UPDATE teaching_day_leave_applications SET status=?,revision=revision+1,reviewer_id=?,response=?,reviewed_at=? WHERE id=? AND status='PENDING'",next,user,response,Timestamp.from(clock.instant()),id);
        if(in.approved()&&cancelling&&db.update("""
                UPDATE teaching_day_leave_applications SET status='CANCELLED',revision=revision+1
                 WHERE id=? AND school_id=? AND status='APPROVED'
                """,parentId,school)!=1)throw fail(409,"原请假状态已变化，请刷新后处理");
        return receipt(user,in.view(),id);
    }
    @Transactional(timeout=15,isolation=Isolation.READ_COMMITTED)
    public Application cancel(long user,String originalId,Cancel input){
        if(input==null)throw fail(400,"请填写销假原因");id(input.requestId());String reason=reason(input.reason());
        var s=student(user,true);var original=receipt(user,"STUDENT",originalId);
        var previous=db.queryForList("SELECT parent_id,reason FROM teaching_day_leave_applications WHERE id=? AND requester_id=?",input.requestId(),user);
        if(!previous.isEmpty()){
            if(originalId.equals(previous.get(0).get("parent_id"))&&reason.equals(previous.get(0).get("reason")))return receipt(user,"STUDENT",input.requestId());
            throw fail(409,"申请编号已使用");
        }
        if(!original.canCancel())throw fail(409,"这张申请暂不能销假，请刷新状态");
        var locked=lockLinkedLessons(s.school(),cancellableLessons(s.school(),originalId));
        lockApplication(s.school(),originalId);
        original=receipt(user,"STUDENT",originalId);if(!original.canCancel())throw fail(409,"这张申请暂不能销假，请刷新状态");
        requireApprover(s,user,original.approvalRole());
        var rows=cancellableLessons(s.school(),originalId);
        requireLockedLinks(locked,rows);
        db.update("INSERT INTO teaching_day_leave_applications(id,school_id,student_id,requester_id,class_id,from_date,to_date,days,approval_role,leave_type,reason,request_kind,parent_id,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,'LEAVE_CANCEL',?,?)",
                input.requestId(),s.school(),s.id(),user,s.classId(),java.sql.Date.valueOf(original.from()),java.sql.Date.valueOf(original.to()),original.days(),original.approvalRole(),original.leaveType(),reason,originalId,Timestamp.from(clock.instant()));
        var cancellation=new DayLeaveProjection.Cancellation(input.requestId(),s.school(),s.id(),user,reason,original.leaveType());
        for(var row:rows){
            String lesson=row.lessonId();var target=teaching.correctionTarget(user,"STUDENT",lesson,null,false);
            if(!"EXCUSED".equals(target.entry().status()))throw fail(409,"原请假考勤已变化，请先核对");
            DayLeaveProjection.linkCancellation(db,cancellation,lesson,row.requestId(),target.lesson().revision(),clock.instant());
        }
        return receipt(user,"STUDENT",input.requestId());
    }
    private List<LinkedLesson> cancellableLessons(long school,String applicationId) {
        Instant now=clock.instant();
        return linkedLessons(school,applicationId).stream()
                .filter(lesson->"APPROVED".equals(lesson.status())&&!lesson.withdrawn()&&!lesson.cancelled()&&lesson.endsAt().isAfter(now)).toList();
    }
    @Transactional(timeout=15,isolation=Isolation.READ_COMMITTED)
    public Application withdraw(long user,String id){
        var current=receipt(user,"STUDENT",id);db.queryForList("SELECT id FROM teaching_day_leave_applications WHERE id=? FOR UPDATE",id);current=receipt(user,"STUDENT",id);
        if("WITHDRAWN".equals(current.status()))return current;if(!current.canWithdraw())throw fail(409,"申请已处理，不能撤回");
        db.update("UPDATE teaching_attendance_requests SET status='WITHDRAWN',pending_slot=NULL,reviewed_at=? WHERE id IN (SELECT request_id FROM teaching_day_leave_lessons WHERE application_id=?) AND status='PENDING'",Timestamp.from(clock.instant()),id);
        db.update("UPDATE teaching_day_leave_applications SET status='WITHDRAWN',revision=revision+1,reviewed_at=? WHERE id=?",Timestamp.from(clock.instant()),id);
        return receipt(user,"STUDENT",id);
    }
}
