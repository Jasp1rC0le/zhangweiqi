package com.campusai.teaching;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** Student requests never change attendance. Leave is decided by the assigned class counselor; corrections by the course teacher. */
@Service
public class AttendanceCorrectionService {
    private final JdbcTemplate db;
    private final TeachingService teaching;
    private final Clock clock;
    private final LeaveAttachments attachments;
    private static final Set<String> REQUESTABLE=Set.of("ON_TIME","LATE","ABSENT","EXCUSED","EARLY_LEAVE");
    @Autowired public AttendanceCorrectionService(JdbcTemplate db,TeachingService teaching){this(db,teaching,Clock.systemUTC());}
    public AttendanceCorrectionService(JdbcTemplate db,TeachingService teaching,Clock clock){this.db=db;this.teaching=teaching;this.clock=clock;this.attachments=new LeaveAttachments(db);}
    public record ReviewPreview(Item request,int lessonRevision,boolean cancelled,boolean canReview,String course,String className,Instant startsAt,Instant endsAt) {}
    @Transactional(readOnly=true)
    public ReviewPreview reviewPreview(long actor,String lesson,String view,String id) {
        if(!Set.of("TEACHER","COUNSELOR","STUDENT").contains(view))throw fail(403,"日期请假请在整单审批入口处理");
        var item=receipt(actor,lesson,view,id);
        var target=reviewTarget(actor,view,lesson,item,false);
        var current=target.lesson();
        boolean allowed=!grouped(id)&&reviewer(view,item.kind())&&item.status().equals("PENDING")&&!current.cancelled()&&reviewWindow(item.kind(),current.endsAt())&&requester(target.school(),id)!=actor;
        String className;
        if(leave(item.kind()))className=db.queryForObject("SELECT b.name FROM teaching_students s JOIN teaching_classes b ON b.id=s.class_id AND b.school_id=s.school_id WHERE s.school_id=? AND s.id=?",String.class,target.school(),item.studentId());
        else className=teaching.rostersEnabled()?db.queryForObject("SELECT b.name FROM teaching_attendance_scopes r JOIN teaching_classes b ON b.id=r.admin_class_id AND b.school_id=r.school_id WHERE r.school_id=? AND r.lesson_id=? AND r.student_id=?",String.class,target.school(),lesson,item.studentId()):current.className();
        return new ReviewPreview(item,current.revision(),current.cancelled(),allowed,current.course(),className,current.startsAt(),current.endsAt());
    }
    private long requester(long school,String id){return db.queryForObject("SELECT requester_id FROM teaching_attendance_requests WHERE school_id=? AND id=?",Long.class,school,id);}
    public record Request(String requestId,int lessonRevision,String requestedStatus,String reason,String kind,String leaveType){
        public Request(String requestId,int lessonRevision,String requestedStatus,String reason,String kind){this(requestId,lessonRevision,requestedStatus,reason,kind,null);}
        public Request(String requestId,int lessonRevision,String requestedStatus,String reason){this(requestId,lessonRevision,requestedStatus,reason,"CORRECTION");}
    }
    public record Review(int lessonRevision,boolean approved,String response,String view){
        public Review(int lessonRevision,boolean approved,String response){this(lessonRevision,approved,response,"TEACHER");}
    }
    public record ConvertToAppeal(String requestId, int lessonRevision) {}
    public record CancelLeave(String requestId,String reason) {}
    public record Item(String id,String lessonId,String studentId,String studentName,String studentNumber,
                       String oldStatus,String requestedStatus,String reason,String status,String response,
                       Instant createdAt,Instant reviewedAt,@JsonIgnore String kind,String leaveType,@JsonIgnore String parentLeaveId){
      @JsonProperty("parentLeaveId") public String cancellationParent(){return "LEAVE_CANCEL".equals(kind)?parentLeaveId:null;}
      @JsonProperty("appealFrom") @JsonInclude(JsonInclude.Include.NON_NULL)
      public String appealFrom(){return LEAVE_APPEAL.equals(kind)?parentLeaveId:null;}
      // A cached client still sees an ordinary counselor-reviewed leave; newer clients also display its subtype.
      @JsonProperty("kind") public String wireKind(){return LEAVE_APPEAL.equals(kind)?"LEAVE":kind;}
      @JsonProperty("leaveAppeal") @JsonInclude(JsonInclude.Include.NON_DEFAULT)
      public boolean leaveAppeal(){return LEAVE_APPEAL.equals(kind);}
      public Item(String id,String lessonId,String studentId,String studentName,String studentNumber,String oldStatus,String requestedStatus,String reason,String status,String response,Instant createdAt,Instant reviewedAt,String kind,String leaveType){this(id,lessonId,studentId,studentName,studentNumber,oldStatus,requestedStatus,reason,status,response,createdAt,reviewedAt,kind,leaveType,null);}
      public Item(String id,String lessonId,String studentId,String studentName,String studentNumber,String oldStatus,String requestedStatus,String reason,String status,String response,Instant createdAt,Instant reviewedAt,String kind){this(id,lessonId,studentId,studentName,studentNumber,oldStatus,requestedStatus,reason,status,response,createdAt,reviewedAt,kind,"UNSPECIFIED");}
    }
    public record Page(List<Item> items,int page,int size,int total,int totalPages,int lessonRevision,int pendingTotal){}
    public record InboxItem(Item request,String course,String className,Instant startsAt,int lessonRevision,boolean cancelled,boolean canReview,
                            boolean canWithdraw,boolean canCancelLeave,
                            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean expiredOrdinaryLeave,
                            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean canConvertToAppeal,
                            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean canReject){
        public InboxItem(Item request,String course,String className,Instant startsAt,int lessonRevision,boolean cancelled,boolean canReview){
            this(request,course,className,startsAt,lessonRevision,cancelled,canReview,false,false,false,false,canReview);
        }
    }
    public record InboxPage(List<InboxItem> items,int page,int size,int total,int totalPages,int pendingTotal){}
    static final String LEAVE_APPEAL = "LEAVE_APPEAL";
    private static boolean leaveApplication(String kind){return "LEAVE".equals(kind)||LEAVE_APPEAL.equals(kind);}
    private static boolean leave(String kind){return leaveApplication(kind)||"LEAVE_CANCEL".equals(kind);}
    private boolean reviewWindow(String kind, Instant endsAt){return LEAVE_APPEAL.equals(kind)||clock.instant().isBefore(endsAt);}
    private static boolean reviewer(String view,String kind){return leave(kind)?"COUNSELOR".equals(view):"CORRECTION".equals(kind)&&"TEACHER".equals(view);}
    private static final String LEGACY_PENDING_LEAVE="r.request_kind='CORRECTION' AND r.requested_status='EXCUSED' AND r.status='PENDING'";
    static final String REQUEST_KIND="(CASE WHEN "+LEGACY_PENDING_LEAVE+" THEN 'LEAVE' ELSE r.request_kind END)";
    private static final String REQUEST_CLASS="(CASE WHEN "+REQUEST_KIND+" IN ('LEAVE','LEAVE_APPEAL','LEAVE_CANCEL') THEN primary_class.name ELSE b.name END)";
    private TeachingService.CorrectionTarget reviewTarget(long actor,String view,String lesson,Item item,boolean lock) {
        if("COUNSELOR".equals(view)&&leave(item.kind()))return teaching.counselorLeaveTarget(actor,lesson,item.studentId(),lock);
        return teaching.correctionTarget(actor,view,lesson,item.studentId(),lock);
    }
    private static ResponseStatusException fail(int status,String text){return new ResponseStatusException(HttpStatus.valueOf(status),text);}
    private static String text(String value){
        if(value==null||value.isBlank()||value.length()>300||value.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'))throw fail(400,"填写300字以内的原因");
        return value.trim();
    }
    private static void uuid(String value){try{if(value==null||!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException();}catch(Exception e){throw fail(400,"申请编号无效");}}
    private Item item(Map<String,Object> row){
        var r=new HashMap<String,Object>();row.forEach((k,v)->r.put(k.toLowerCase(Locale.ROOT),v));
        String kind=Objects.toString(r.get("request_kind"),"CORRECTION");
        boolean legacyLeave="CORRECTION".equals(kind)&&"EXCUSED".equals(r.get("requested_status"))&&"PENDING".equals(r.get("status"));
        return new Item((String)r.get("id"),(String)r.get("lesson_id"),(String)r.get("student_id"),(String)r.get("student_name"),(String)r.get("student_number"),
                (String)r.get("old_status"),(String)r.get("requested_status"),(String)r.get("reason"),(String)r.get("status"),
                Objects.toString(r.get("response"),""),((Timestamp)r.get("created_at")).toInstant(),r.get("reviewed_at") instanceof Timestamp t?t.toInstant():null,
                legacyLeave?"LEAVE":kind,legacyLeave?"UNSPECIFIED":Objects.toString(r.get("leave_type"),"UNSPECIFIED"),(String)r.get("parent_leave_id"));
    }
    private Item visibleItem(Map<String,Object> row,String view){
        var item=item(row);
        if(!leave(item.kind())||"STUDENT".equals(view)||"COUNSELOR".equals(view))return item;
        return new Item(item.id(),item.lessonId(),item.studentId(),item.studentName(),item.studentNumber(),
                item.oldStatus(),item.requestedStatus(),"",item.status(),"",
                item.createdAt(),item.reviewedAt(),item.kind(),item.leaveType(),LEAVE_APPEAL.equals(item.kind())?null:item.parentLeaveId());
    }
    private static final String REQUEST_ROWS=" FROM teaching_attendance_requests r JOIN teaching_attendance a ON a.lesson_id=r.lesson_id AND a.student_id=r.student_id ";
    private static final String REQUEST_FIELDS="SELECT r.*,a.student_name,a.student_number";
    private static final String SELECT=REQUEST_FIELDS+REQUEST_ROWS;
    private boolean grouped(String id){return com.campusai.database.DatabaseTables.exists(db,"teaching_day_leave_lessons")&&db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_lessons WHERE request_id=?",Integer.class,id)>0;}
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Item request(long user,String lesson,Request input){
        return request(user,lesson,input,List.of());
    }
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Item request(long user,String lesson,Request input,List<MultipartFile> files){
        if(input==null)throw fail(400,"缺少申请");uuid(input.requestId);String reason=text(input.reason);
        String kind=input.kind==null?"CORRECTION":input.kind;
        String leaveType=leaveApplication(kind)?Objects.toString(input.leaveType,"UNSPECIFIED"):"NONE";
        if(!Set.of("PERSONAL","OFFICIAL","SICK","UNSPECIFIED","NONE").contains(leaveType)||leaveApplication(kind)&&"NONE".equals(leaveType)||!leaveApplication(kind)&&input.leaveType!=null&&!Set.of("NONE","UNSPECIFIED").contains(input.leaveType))throw fail(400,"选择事假、公假或病假");
        if(!Set.of("CORRECTION","LEAVE",LEAVE_APPEAL).contains(kind)||leaveApplication(kind)&&!"EXCUSED".equals(input.requestedStatus))throw fail(400,"申请类型无效");
        if(!leaveApplication(kind)&&files!=null&&!files.isEmpty())throw fail(400,"佐证材料只用于请假申请");
        if(!REQUESTABLE.contains(Objects.toString(input.requestedStatus,"")))throw fail(400,"选择有效考勤状态");
        var target=teaching.correctionTarget(user,"STUDENT",lesson,null,true);
        var existing=db.queryForList(SELECT+"WHERE r.id=?",input.requestId);
        if(!existing.isEmpty()){
            var prior=existing.get(0);var result=item(prior);
            long requester=((Number)prior.entrySet().stream().filter(e->e.getKey().equalsIgnoreCase("requester_id")).findFirst().orElseThrow().getValue()).longValue();
            if(requester!=user||!result.lessonId.equals(lesson)||!result.studentId.equals(target.entry().studentId())||!result.requestedStatus.equals(input.requestedStatus)||!result.reason.equals(reason)||!result.kind.equals(kind)||leaveApplication(kind)&&!result.leaveType.equals(leaveType))throw fail(409,"申请编号已使用，请重新读取");
            if(leaveApplication(kind))attachments.requireSame(LeaveAttachments.Parent.LESSON,input.requestId,files);
            return result;
        }
        if("EXCUSED".equals(input.requestedStatus)&&!leaveApplication(kind))throw fail(400,"请使用申请请假，由所属班级辅导员审批");
        if(target.lesson().cancelled())throw fail(409,"课程已取消，不能提交申请");
        if(leaveApplication(kind)){
            Instant now=clock.instant();
            if (LEAVE_APPEAL.equals(kind)) {
                if ("UNSPECIFIED".equals(leaveType)) throw fail(400,"请选择申诉的请假类型");
                if (now.isBefore(target.lesson().startsAt()) || (now.isBefore(target.lesson().endsAt())
                        && !target.lesson().finalized() && "UNKNOWN".equals(target.entry().status())))
                    throw fail(409,"本节尚未登记考勤，请使用申请请假");
            } else if (!now.isBefore(target.lesson().endsAt())) throw fail(409,"课程已结束，请使用申诉请假");
            teaching.requireLeaveCounselor(target,user);
        }else if(clock.instant().isBefore(target.lesson().startsAt()))throw fail(409,"课程未开始，暂不能申请更正；请假请使用请假入口");
        if(input.lessonRevision!=target.lesson().revision())throw fail(409,"考勤已更新，请重新读取后申请");
        if(leaveApplication(kind)){
            if(hasApprovedOnlineLeave(target.school(),lesson,target.entry().studentId(),target.entry().status()))throw fail(400,"该课程已有已获批请假");
        }else if(input.requestedStatus.equals(target.entry().status()))throw fail(400,"所选状态与当前记录相同");
        if(db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests WHERE school_id=? AND lesson_id=? AND student_id=? AND status='PENDING'",Integer.class,target.school(),lesson,target.entry().studentId())>0)throw fail(409,"已有申请待处理");
        boolean typed=LeaveTypes.ready(db);if(!typed&&!Set.of("NONE","UNSPECIFIED").contains(leaveType))throw fail(503,"请假分类尚未启用，请刷新后重试");
        var evidence=leaveApplication(kind)?LeaveAttachments.read(files):List.<LeaveAttachments.File>of();
        var insert=new ArrayList<Object>(Arrays.asList(input.requestId,target.school(),lesson,target.entry().studentId(),user,input.lessonRevision,target.entry().status(),input.requestedStatus,reason,Timestamp.from(clock.instant()),kind));if(typed)insert.add(leaveType);
        try{db.update("INSERT INTO teaching_attendance_requests(id,school_id,lesson_id,student_id,requester_id,observed_revision,old_status,requested_status,reason,created_at,request_kind"+(typed?",leave_type":"")+") VALUES("+String.join(",",Collections.nCopies(insert.size(),"?"))+")",insert.toArray());}
        catch(DuplicateKeyException duplicate){throw fail(409,"申请已提交，请重新读取");}
        if(!evidence.isEmpty())attachments.insert(LeaveAttachments.Parent.LESSON,input.requestId,user,evidence);
        return item(db.queryForMap(SELECT+"WHERE r.id=?",input.requestId));
    }
    private Item ownedLeave(long user,TeachingService.CorrectionTarget target,String id) {
        var rows=db.queryForList(SELECT+"WHERE r.id=? AND r.school_id=? AND r.lesson_id=? AND r.student_id=? AND r.requester_id=? AND "+REQUEST_KIND+" IN ('LEAVE','LEAVE_APPEAL','LEAVE_CANCEL') FOR UPDATE",
                id,target.school(),target.lesson().id(),target.entry().studentId(),user);
        if(rows.isEmpty())throw fail(404,"未查到你的请假申请");
        return item(rows.get(0));
    }
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Item withdraw(long user,String lesson,String id) {
        uuid(id);
        var target=teaching.correctionTarget(user,"STUDENT",lesson,null,true);
        var request=ownedLeave(user,target,id);
        if(grouped(id))throw fail(409,"这是一张按天请假单，请在申请进度中撤回整张申请");
        if("WITHDRAWN".equals(request.status()))return request;
        if(!"PENDING".equals(request.status()))throw fail(409,"这条申请已处理，请刷新记录");
        canonicalizeLegacyLeave(request);
        if(db.update("UPDATE teaching_attendance_requests SET status='WITHDRAWN',pending_slot=NULL,reviewed_at=? WHERE id=? AND status='PENDING'",
                Timestamp.from(clock.instant()),id)!=1)throw fail(409,"申请已变化，请刷新记录");
        return item(db.queryForMap(SELECT+"WHERE r.id=?",id));
    }
    /** Replace the student's own expired, pending course leave with an appeal in one transaction. */
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Item convertToAppeal(long user, String lesson, String originalId, ConvertToAppeal input) {
        uuid(originalId);
        if (input == null) throw fail(400,"缺少申诉请求");
        uuid(input.requestId());
        var target = teaching.correctionTarget(user,"STUDENT",lesson,null,true);
        var original = ownedLeave(user,target,originalId);
        if (!"LEAVE".equals(original.kind()) || grouped(originalId)) throw fail(409,"只能转换本人单节课程的普通请假");
        var existing = db.queryForList(SELECT+"WHERE r.id=? FOR UPDATE",input.requestId());
        if (!existing.isEmpty()) {
            var previous = item(existing.get(0));
            if (LEAVE_APPEAL.equals(previous.kind()) && originalId.equals(previous.appealFrom())
                    && lesson.equals(previous.lessonId()) && target.entry().studentId().equals(previous.studentId())
                    && requester(target.school(),previous.id())==user) return previous;
            throw fail(409,"申诉编号已使用，请刷新申请进度");
        }
        if (!"PENDING".equals(original.status())) throw fail(409,"原申请已处理，请刷新申请进度");
        Instant now = clock.instant();
        if (target.lesson().cancelled() || now.isBefore(target.lesson().endsAt())
                || hasApprovedOnlineLeave(target.school(),lesson,target.entry().studentId(),target.entry().status())) throw fail(409,"课程或考勤状态已变化，请重新核对");
        if (input.lessonRevision()!=target.lesson().revision()) throw fail(409,"本节考勤已更新，请刷新后再确认");
        teaching.requireLeaveCounselor(target,user);
        if (!Set.of("PERSONAL","SICK","OFFICIAL").contains(original.leaveType())
                || attachments.list(LeaveAttachments.Parent.LESSON,originalId).isEmpty())
            throw fail(409,"原申请的假别或材料不完整，请撤回后补齐并申诉");
        if (db.update("UPDATE teaching_attendance_requests SET status='WITHDRAWN',pending_slot=NULL,reviewed_at=?,response=? WHERE id=? AND status='PENDING'",
                Timestamp.from(now),"本人已转为课后申诉",originalId)!=1) throw fail(409,"原申请已变化，请刷新");
        db.update("""
                INSERT INTO teaching_attendance_requests(id,school_id,lesson_id,student_id,requester_id,observed_revision,
                    old_status,requested_status,reason,created_at,request_kind,leave_type,parent_leave_id)
                SELECT ?,school_id,lesson_id,student_id,requester_id,?,?,'EXCUSED',reason,?,'LEAVE_APPEAL',leave_type,id
                FROM teaching_attendance_requests WHERE id=? AND school_id=? AND lesson_id=? AND requester_id=?
                """,input.requestId(),target.lesson().revision(),target.entry().status(),Timestamp.from(now),
                originalId,target.school(),lesson,user);
        return item(db.queryForMap(SELECT+"WHERE r.id=?",input.requestId()));
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Item cancelLeave(long user,String lesson,String originalId,CancelLeave input) {
        uuid(originalId);
        if(input==null)throw fail(400,"缺少销假申请");
        uuid(input.requestId());String reason=text(input.reason());
        var target=teaching.correctionTarget(user,"STUDENT",lesson,null,true);
        var original=ownedLeave(user,target,originalId);
        if(grouped(originalId))throw fail(409,"这是一张按天请假单，请在申请进度中申请销假");
        var existing=db.queryForList(SELECT+"WHERE r.id=?",input.requestId());
        if(!existing.isEmpty()){
            var prior=item(existing.get(0));
            if("LEAVE_CANCEL".equals(prior.kind())&&originalId.equals(prior.parentLeaveId())&&lesson.equals(prior.lessonId())
                    &&target.entry().studentId().equals(prior.studentId())&&requester(target.school(),prior.id())==user&&reason.equals(prior.reason()))return prior;
            throw fail(409,"申请编号已使用，请刷新记录");
        }
        if (!clock.instant().isBefore(target.lesson().endsAt())) throw fail(409,"课程已结束，不能提交销假申请");
        requireActiveLeave(target,original);
        teaching.requireLeaveCounselor(target,user);
        if(db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests WHERE school_id=? AND lesson_id=? AND student_id=? AND pending_slot=1",
                Integer.class,target.school(),lesson,target.entry().studentId())>0)throw fail(409,"已有申请待处理");
        try{
            db.update("""
                    INSERT INTO teaching_attendance_requests(id,school_id,lesson_id,student_id,requester_id,observed_revision,
                        old_status,requested_status,reason,created_at,request_kind,leave_type,parent_leave_id)
                    VALUES(?,?,?,?,?,?,'EXCUSED','UNKNOWN',?,?,'LEAVE_CANCEL',?,?)
                    """,input.requestId(),target.school(),lesson,target.entry().studentId(),user,target.lesson().revision(),
                    reason,Timestamp.from(clock.instant()),original.leaveType(),originalId);
        }catch(DuplicateKeyException duplicate){throw fail(409,"已有申请，请刷新记录");}
        return item(db.queryForMap(SELECT+"WHERE r.id=?",input.requestId()));
    }
    private void requireActiveLeave(TeachingService.CorrectionTarget target,Item original) {
        if(target.lesson().cancelled()||!leaveApplication(original.kind())||!"APPROVED".equals(original.status())||!"EXCUSED".equals(target.entry().status()))
            throw fail(409,"当前没有可销假的已获批请假，请刷新记录");
        if(db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests WHERE school_id=? AND lesson_id=? AND student_id=? AND request_kind IN ('LEAVE','LEAVE_APPEAL') AND status='APPROVED'",
                Integer.class,target.school(),target.lesson().id(),target.entry().studentId())!=1)
            throw fail(409,"这节课有多条获批记录，请先核对");
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Item receipt(long user,String lesson,String view,String id){
        uuid(id);uuid(lesson);
        var access=teaching.requestAccess(user,view);
        var args=new ArrayList<Object>(access.arguments());
        args.add(lesson);args.add(id);
        var rows=db.queryForList("SELECT r.*,a.student_name,a.student_number"+requestJoins()
                +access.where()+" AND r.lesson_id=? AND r.id=?",args.toArray());
        if(rows.isEmpty())throw fail(404,"未查到此更正申请");
        return visibleItem(rows.get(0),view);
    }
    private String evidenceSource(long user,String lesson,String view,String id){
        if(!Set.of("STUDENT","COUNSELOR").contains(view))throw fail(403,"当前身份没有查看请假材料的权限");
        var request = receipt(user,lesson,view,id);
        if (!leaveApplication(request.kind())) throw fail(404,"未找到可查看的请假材料");
        if (grouped(id)) throw fail(409,"这次请假按天提交，请到按天请假单查看材料");
        if (request.appealFrom()==null) return id;
        var original = receipt(user,lesson,view,request.appealFrom());
        if (!"LEAVE".equals(original.kind()) || !request.studentId().equals(original.studentId()) || grouped(original.id()))
            throw fail(404,"未找到本申请关联的佐证材料");
        return original.id();
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<LeaveAttachments.Info> listAttachments(long user,String lesson,String view,String id){
        return attachments.list(LeaveAttachments.Parent.LESSON,evidenceSource(user,lesson,view,id));
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public LeaveAttachments.Download downloadAttachment(long user,String lesson,String view,String id,String fileId){
        return attachments.download(LeaveAttachments.Parent.LESSON,evidenceSource(user,lesson,view,id),fileId);
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Page page(long user,String lesson,String view,String state,int page,int size){
        if(page<0||page>100000||size!=20||!Set.of("ALL","PENDING").contains(Objects.toString(state,"")))throw fail(400,"更正列表参数无效");
        if("COUNSELOR".equals(view)){
            var authorizedLesson=teaching.counselorRequestLesson(user,lesson);
            var access=teaching.requestAccess(user,view);
            var arguments=new ArrayList<Object>(access.arguments());arguments.add(lesson);
            String from=requestJoins()+access.where()+" AND r.lesson_id=?";
            return requestPage(from,arguments,view,state,page,size,authorizedLesson.revision());
        }
        var scope=teaching.correctionScope(user,view,lesson);
        var args=new ArrayList<Object>(List.of(scope.school(),lesson));
        String where="WHERE r.school_id=? AND r.lesson_id=? AND r.student_id IN ("+String.join(",",Collections.nCopies(scope.studentIds().size(),"?"))+")";
        if(scope.studentIds().isEmpty())where="WHERE 1=0 AND r.school_id=? AND r.lesson_id=?";else args.addAll(scope.studentIds());
        if("STUDENT".equals(view)){where+=" AND r.requester_id=?";args.add(user);}
        return requestPage(REQUEST_ROWS+where,args,view,state,page,size,scope.lesson().revision());
    }
    private Page requestPage(String from,List<Object> args,String view,String state,int page,int size,int revision){
        String pendingWhere=from+" AND r.status='PENDING'";
        if("PENDING".equals(state))from=pendingWhere;
        int total=db.queryForObject("SELECT COUNT(*)"+from,Integer.class,args.toArray()),pages=(total+size-1)/size;
        int pending=db.queryForObject("SELECT COUNT(*)"+pendingWhere,Integer.class,args.toArray());
        if(page>0&&page>=pages)throw fail(400,"列表已变化，请返回第一页");
        args.add(size);args.add(page*size);
        var rows=db.queryForList(REQUEST_FIELDS+from+" ORDER BY CASE WHEN r.status='PENDING' THEN 0 ELSE 1 END,r.created_at DESC,r.id LIMIT ? OFFSET ?",args.toArray());
        return new Page(rows.stream().map(row->visibleItem(row,view)).toList(),page,size,total,pages,revision,pending);
    }
    private String requestJoins(){
        String from=" FROM teaching_attendance_requests r"
                +" JOIN teaching_attendance a ON a.lesson_id=r.lesson_id AND a.student_id=r.student_id"
                +" JOIN teaching_lessons l ON l.id=r.lesson_id AND l.school_id=r.school_id"
                +" JOIN teaching_courses c ON c.id=l.course_id AND c.school_id=l.school_id"
                +" JOIN teaching_students primary_student ON primary_student.id=r.student_id AND primary_student.school_id=r.school_id"
                +" JOIN teaching_classes primary_class ON primary_class.id=primary_student.class_id AND primary_class.school_id=r.school_id";
        if(teaching.rostersEnabled()){
            from+=" JOIN teaching_attendance_scopes captured ON captured.school_id=r.school_id"
                    +" AND captured.lesson_id=r.lesson_id AND captured.student_id=r.student_id"
                    +" JOIN teaching_classes b ON b.id=captured.admin_class_id AND b.school_id=r.school_id";
        }else from+=" JOIN teaching_classes b ON b.id=l.class_id AND b.school_id=l.school_id";
        return from;
    }

    /** All-date inbox: future leave requests must not disappear behind the current teaching week. */
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public InboxPage inbox(long user,String view,String state,int page,int size){return inbox(user,view,state,page,size,"ALL");}
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public InboxPage inbox(long user,String view,String state,int page,int size,String leaveType){
        return inbox(user,view,state,page,size,leaveType,"ALL",null,null,"");
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public InboxPage inbox(long user,String view,String state,int page,int size,String leaveType,String kind,LocalDate from,LocalDate to,String search){
        if(!Set.of("ALL","PERSONAL","OFFICIAL","SICK","UNSPECIFIED").contains(Objects.toString(leaveType,"")))throw fail(400,"请假分类无效");
        if(page<0||page>100000||size!=20||!Set.of("ALL","PENDING","APPROVED").contains(Objects.toString(state,""))
                ||!Set.of("ALL","LEAVE",LEAVE_APPEAL,"LEAVE_CANCEL").contains(Objects.toString(kind,"")))throw fail(400,"申请列表参数无效");
        if((from==null)!=(to==null)||from!=null&&(from.getYear()<2000||to.getYear()>2100||to.isBefore(from)||to.isAfter(from.plusDays(365))))throw fail(400,"申请查询日期无效");
        String query=Objects.toString(search,"").strip();
        if(query.length()>100||query.codePoints().anyMatch(Character::isISOControl))throw fail(400,"搜索词无效");
        var access=teaching.requestAccess(user,view);
        String joins=requestJoins();
        String actionable=" AND r.status='PENDING' AND l.cancelled=FALSE";
        if("COUNSELOR".equals(view))actionable+=" AND "+REQUEST_KIND+" IN ('LEAVE','LEAVE_APPEAL','LEAVE_CANCEL')";
        else if("TEACHER".equals(view))actionable+=" AND "+REQUEST_KIND+"='CORRECTION'";
        String filters=access.where();
        if(com.campusai.database.DatabaseTables.exists(db,"teaching_day_leave_lessons"))filters+=" AND NOT EXISTS(SELECT 1 FROM teaching_day_leave_lessons dl WHERE dl.request_id=r.id)";
        var args=new ArrayList<Object>(access.arguments());
        if(!"ALL".equals(leaveType)&&!LeaveTypes.ready(db))throw fail(503,"请假分类尚未启用");
        if(!"ALL".equals(leaveType)){filters+=" AND "+REQUEST_KIND+" IN ('LEAVE','LEAVE_APPEAL','LEAVE_CANCEL') AND (CASE WHEN "+LEGACY_PENDING_LEAVE+" THEN 'UNSPECIFIED' ELSE r.leave_type END)=?";args.add(leaveType);}
        if ("LEAVE".equals(kind)) filters+=" AND "+REQUEST_KIND+" IN ('LEAVE','LEAVE_APPEAL')";
        else if(!"ALL".equals(kind)){filters+=" AND "+REQUEST_KIND+"=?";args.add(kind);}
        if(from!=null){
            var zone=ZoneId.of("Asia/Shanghai");
            filters+=" AND l.starts_at>=? AND l.starts_at<?";
            args.add(Timestamp.from(from.atStartOfDay(zone).toInstant()));args.add(Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()));
        }
        if(!query.isEmpty()){
            String like="%"+query.replace("!","!!").replace("%","!%").replace("_","!_")+"%";
            filters+=" AND (c.name LIKE ? ESCAPE '!' OR a.student_name LIKE ? ESCAPE '!' OR a.student_number LIKE ? ESCAPE '!' OR "+REQUEST_CLASS+" LIKE ? ESCAPE '!')";
            args.addAll(List.of(like,like,like,like));
        }
        String where=filters+switch(state){case "PENDING"->actionable;case "APPROVED"->" AND r.status='APPROVED' AND l.cancelled=FALSE";default->"";};
        int total=db.queryForObject("SELECT COUNT(*)"+joins+where,Integer.class,args.toArray());
        int pending=db.queryForObject("SELECT COUNT(*)"+joins+filters+actionable,Integer.class,args.toArray());
        int pages=(total+size-1)/size;if(page>0&&page>=pages)throw fail(400,"列表已变化，请返回第一页");
        args.add(size);args.add(page*size);
        String withEvidence = "STUDENT".equals(view) && com.campusai.database.DatabaseTables.exists(db,"teaching_leave_attachments")
                && com.campusai.database.DatabaseTables.hasColumn(db,"teaching_attendance_requests","parent_leave_id")
                ? "EXISTS(SELECT 1 FROM teaching_leave_attachments evidence WHERE evidence.lesson_request_id=r.id)" : "FALSE";
        var rows=db.queryForList("""
                SELECT r.*,a.student_name,a.student_number,a.status AS attendance_status,c.name AS course,
                    %s AS class_name,l.starts_at,l.ends_at,l.revision AS lesson_revision,l.cancelled,%s AS has_evidence,
                    (a.status='EXCUSED' AND EXISTS(SELECT 1 FROM teaching_attendance_requests approved_leave
                        WHERE approved_leave.school_id=r.school_id AND approved_leave.lesson_id=r.lesson_id
                          AND approved_leave.student_id=r.student_id AND approved_leave.request_kind IN ('LEAVE','LEAVE_APPEAL')
                          AND approved_leave.status='APPROVED')) AS leave_approved,
                    EXISTS(SELECT 1 FROM teaching_attendance_requests pending
                        WHERE pending.school_id=r.school_id AND pending.lesson_id=r.lesson_id
                          AND pending.student_id=r.student_id AND pending.pending_slot=1) AS has_pending
                """.formatted(REQUEST_CLASS,withEvidence)+joins+where+" ORDER BY CASE WHEN r.status='PENDING' THEN 0 ELSE 1 END,COALESCE(r.reviewed_at,r.created_at) DESC,r.id LIMIT ? OFFSET ?",args.toArray());
        var items=rows.stream().map(raw->{
            var row=new HashMap<String,Object>();raw.forEach((k,v)->row.put(k.toLowerCase(Locale.ROOT),v));var request=visibleItem(row,view);
            boolean cancelled=flag(row.get("cancelled")),own="STUDENT".equals(view);
            boolean expiredLeave = !cancelled && "PENDING".equals(request.status) && "LEAVE".equals(request.kind)
                    && !clock.instant().isBefore(((Timestamp)row.get("ends_at")).toInstant());
            boolean canDecide = !cancelled && "PENDING".equals(request.status) && reviewer(view,request.kind)
                    && ((Number)row.get("requester_id")).longValue()!=user
                    && (leave(request.kind) || !clock.instant().isBefore(((Timestamp)row.get("starts_at")).toInstant()));
            return new InboxItem(request,(String)row.get("course"),(String)row.get("class_name"),((Timestamp)row.get("starts_at")).toInstant(),((Number)row.get("lesson_revision")).intValue(),cancelled,
                    canDecide && reviewWindow(request.kind,((Timestamp)row.get("ends_at")).toInstant()),
                    own&&"PENDING".equals(request.status)&&leave(request.kind),
                    own&&!cancelled&&leaveApplication(request.kind)&&clock.instant().isBefore(((Timestamp)row.get("ends_at")).toInstant())&&"APPROVED".equals(request.status)&&"EXCUSED".equals(row.get("attendance_status"))&&!flag(row.get("has_pending")),
                    expiredLeave, own && expiredLeave && !request.leaveType.equals("UNSPECIFIED")
                            && !flag(row.get("leave_approved")) && flag(row.get("has_evidence")),canDecide);
        }).toList();
        return new InboxPage(items,page,size,total,pages,pending);
    }
    private boolean hasApprovedOnlineLeave(long school,String lesson,String student,String currentStatus){
        if(!"EXCUSED".equals(currentStatus))return false;
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM teaching_attendance_requests WHERE school_id=? AND lesson_id=? AND student_id=? AND request_kind IN ('LEAVE','LEAVE_APPEAL') AND status='APPROVED')",
                Boolean.class,school,lesson,student));
    }
    private static boolean flag(Object value){return Boolean.TRUE.equals(value)||value instanceof Number n&&n.intValue()!=0;}
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Item review(long user,String lesson,String id,Review input){
        uuid(id);if(input==null)throw fail(400,"缺少处理结果");String response=text(input.response);
        // Read the request through the same scope as the inbox before acquiring write locks.
        String view=input.view==null?"TEACHER":input.view;
        if(!Set.of("TEACHER","COUNSELOR").contains(view))throw fail(403,"当前身份不能审批");
        var initial=receipt(user,lesson,view,id);
        if(grouped(id))throw fail(409,"请在按天请假单中审批，不能拆开审批或绕过天数规则");
        if(!reviewer(view,initial.kind))throw fail(403,"请假由主专业辅导员审批，更正由任课教师处理");
        var target=reviewTarget(user,view,lesson,initial,true);
        var raw=db.queryForMap(SELECT+"WHERE r.school_id=? AND r.lesson_id=? AND r.id=? FOR UPDATE",target.school(),lesson,id);
        var row=new HashMap<String,Object>();raw.forEach((k,v)->row.put(k.toLowerCase(Locale.ROOT),v));
        var current=item(raw);String status=input.approved?"APPROVED":"REJECTED";
        if(!current.studentId.equals(target.entry().studentId())||!reviewer(view,current.kind))throw fail(409,"申请归属已变化，请重新读取");
        if(((Number)row.get("requester_id")).longValue()==user)throw fail(403,"不能处理自己的更正申请");
        if(!"PENDING".equals(current.status)){
            if(status.equals(current.status)&&response.equals(current.response)&&row.get("reviewer_id") instanceof Number n&&n.longValue()==user)return current;
            throw fail(409,"申请已处理，请重新读取");
        }
        if(input.approved&&!reviewWindow(current.kind(),target.lesson().endsAt()))throw fail(409,"课程已结束，不能覆盖已锁定考勤；请联系管理员审计纠错");
        if(target.lesson().cancelled()||!leave(current.kind)&&clock.instant().isBefore(target.lesson().startsAt()))throw fail(409,"课程状态已变化，请重新核对");
        if(input.lessonRevision!=target.lesson().revision())throw fail(409,"点名已变化，请重新读取后处理");
        if(input.approved){
            if((!leave(current.kind)||LEAVE_APPEAL.equals(current.kind))&&!target.entry().status().equals(current.oldStatus))throw fail(409,"该同学的考勤已更正，请核对最新记录后处理申请");
            if("LEAVE_CANCEL".equals(current.kind)){
                approveCancellation(user,target,current,response);
            }else if(leaveApplication(current.kind)){
                if(!"EXCUSED".equals(current.requestedStatus))throw fail(409,"请假申请状态异常，请核对");
                if (LEAVE_APPEAL.equals(current.kind))
                    teaching.approveLeaveAppeal(user,target,input.lessonRevision,current.oldStatus,response);
                else teaching.approveLeave(user,target,input.lessonRevision,target.entry().status(),response);
            }else teaching.markPage(user,lesson,new TeachingService.RollCall(input.lessonRevision,List.of(new TeachingService.Mark(current.studentId,current.requestedStatus)),response,false),0,50,current.studentNumber);
        }
        canonicalizeLegacyLeave(current);
        if(db.update("UPDATE teaching_attendance_requests SET status=?,pending_slot=NULL,reviewer_id=?,response=?,reviewed_at=? WHERE id=? AND status='PENDING'",
                status,user,response,Timestamp.from(clock.instant()),id)!=1)throw fail(409,"申请已处理，请重新读取");
        return item(db.queryForMap(SELECT+"WHERE r.id=?",id));
    }
    private void canonicalizeLegacyLeave(Item item) {
        if(!"LEAVE".equals(item.kind())||!"UNSPECIFIED".equals(item.leaveType()))return;
        String type=LeaveTypes.ready(db)?",leave_type='UNSPECIFIED'":"";
        db.update("UPDATE teaching_attendance_requests SET request_kind='LEAVE'"+type+" WHERE id=? AND request_kind='CORRECTION' AND requested_status='EXCUSED' AND status='PENDING'",item.id());
    }
    private void approveCancellation(long actor,TeachingService.CorrectionTarget target,Item current,String response){
        if(current.parentLeaveId()==null)throw fail(409,"找不到原请假记录，请重新核对");
        String lesson=target.lesson().id(),student=target.entry().studentId();
        var originals=db.queryForList(SELECT+"WHERE r.id=? AND r.school_id=? AND r.lesson_id=? AND r.student_id=? FOR UPDATE",
                current.parentLeaveId(),target.school(),lesson,student);
        if(originals.size()!=1)throw fail(409,"原请假记录已变化，请重新核对");
        requireActiveLeave(target,item(originals.get(0)));
        if(db.update("UPDATE teaching_attendance_requests SET status='CANCELLED' WHERE id=? AND status='APPROVED'",current.parentLeaveId())!=1)
            throw fail(409,"原请假记录已变化，请重新核对");
        teaching.reopenAfterLeaveCancellation(actor,target,response);
    }
}
