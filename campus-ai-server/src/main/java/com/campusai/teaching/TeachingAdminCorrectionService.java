package com.campusai.teaching;
import com.campusai.database.DatabaseTables;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
@Service
public class TeachingAdminCorrectionService {
 private final JdbcTemplate db;private final Clock clock;
 @Value("${app.teaching.enabled:true}") private boolean teachingEnabled = true;
 @Value("${app.teaching.roster-enabled:false}") private boolean rostered;
 @org.springframework.beans.factory.annotation.Autowired public TeachingAdminCorrectionService(JdbcTemplate db){this(db,Clock.systemUTC());}
 public TeachingAdminCorrectionService(JdbcTemplate db,Clock clock){this.db=db;this.clock=clock;}
 public record Correction(String studentId,int revision,String previousStatus,String status,String reason,String requestId,Boolean traceless){
  public Correction(String studentId,int revision,String previousStatus,String status,String reason,String requestId){this(studentId,revision,previousStatus,status,reason,requestId,Boolean.FALSE);}
 }
 private static ResponseStatusException error(int code,String text){return new ResponseStatusException(HttpStatus.valueOf(code),text);}
 private long school(long actor){if(!teachingEnabled)throw error(503,"教学考勤功能未启用");var list=db.queryForList("SELECT school_id FROM users WHERE id=? AND role='ADMIN' AND status=1 AND school_id>0",Long.class,actor);if(list.size()!=1)throw error(403,"需要本校管理员");return list.get(0);}
 private void id(String value){if(value==null||!value.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))throw error(400,"记录编号无效");}
 private Map<String,Object> record(long school,String lesson,String student,boolean lock){
  id(lesson);id(student);
  String withdrawnGuard=rostered&&DatabaseTables.exists(db,"teaching_attendance_scopes")
      ?" AND EXISTS(SELECT 1 FROM teaching_attendance_scopes s WHERE s.lesson_id=l.id AND s.student_id=a.student_id AND s.school_id=l.school_id AND s.withdrawn=FALSE)":"";
  var rows=db.queryForList("SELECT l.revision,l.starts_at,l.cancelled,a.status FROM teaching_lessons l JOIN teaching_attendance a ON a.lesson_id=l.id WHERE l.school_id=? AND l.id=? AND a.student_id=?"+withdrawnGuard+(lock?" FOR UPDATE":""),school,lesson,student);
  if(rows.size()!=1)throw error(404,"记录不存在或不在管理范围");
  Object cancelled=rows.get(0).get("cancelled");
  if(Boolean.TRUE.equals(cancelled)||(cancelled instanceof Number n&&n.intValue()!=0))throw error(409,"课程已取消，不能修改考勤记录");
  return rows.get(0);
 }
 public Map<String,Object> preview(long actor,String lesson,String student){var row=record(school(actor),lesson,student,false);return Map.of("revision",row.get("revision"),"status",row.get("status"));}
 @Transactional public void correct(long actor,String lesson,Correction input){
  long school=school(actor);if(input==null)throw error(400,"更正资料缺失");
  boolean traceless=Boolean.TRUE.equals(input.traceless());
  id(lesson);id(input.studentId());
  if(!traceless)id(input.requestId());
  else if(input.requestId()!=null&&!input.requestId().isBlank())id(input.requestId());
  if(input.status()==null||!Set.of("UNKNOWN","ON_TIME","LATE","ABSENT","EXCUSED","EARLY_LEAVE").contains(input.status()))throw error(400,"需要有效考勤状态");
  if(!traceless&&(input.reason()==null||input.reason().isBlank()))throw error(400,"需要有效状态和更正原因");
  if(input.reason()!=null&&(input.reason().length()>300||input.reason().chars().anyMatch(Character::isISOControl)))throw error(400,"更正原因须在300字以内且不含控制字符");
  if(rostered&&DatabaseTables.exists(db,"teaching_course_rosters")){
   db.queryForList("SELECT r.course_id FROM teaching_course_rosters r JOIN teaching_lessons l ON l.course_id=r.course_id AND l.school_id=r.school_id WHERE l.id=? AND l.school_id=? FOR UPDATE",lesson,school);
  }
  var row=record(school,lesson,input.studentId(),true);
  if(!traceless){
   var prior=db.queryForList("SELECT actor_id,lesson_id,student_id,new_status,reason FROM teaching_attendance_audit WHERE id=? AND school_id=?",input.requestId(),school);
   if(!prior.isEmpty()){var old=prior.get(0);if(((Number)old.get("actor_id")).longValue()==actor&&lesson.equals(old.get("lesson_id"))&&input.studentId().equals(old.get("student_id"))&&input.status().equals(old.get("new_status"))&&input.reason().trim().equals(old.get("reason")))return;throw error(409,"请求编号已用于其他更正");}
  }
  if(((Number)row.get("revision")).intValue()!=input.revision()||!Objects.equals(row.get("status"),input.previousStatus()))throw error(409,"记录已变化，请重新核对");
  if(!traceless&&((Timestamp)row.get("starts_at")).toInstant().isAfter(clock.instant()))throw error(409,"未来课次不能提前写出勤事实");
  if(input.status().equals(row.get("status")))return;
  boolean hasApprovedLeave=DatabaseTables.exists(db,"teaching_attendance_requests")
      &&Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM teaching_attendance_requests WHERE school_id=? AND lesson_id=? AND student_id=? AND request_kind IN ('LEAVE','LEAVE_APPEAL') AND status='APPROVED')",Boolean.class,school,lesson,input.studentId()));
  if("EXCUSED".equals(row.get("status"))&&!"EXCUSED".equals(input.status())&&hasApprovedLeave){
   db.update("UPDATE teaching_attendance_requests SET status='CLOSED',pending_slot=NULL WHERE school_id=? AND lesson_id=? AND student_id=? AND request_kind IN ('LEAVE','LEAVE_APPEAL') AND status='APPROVED'",school,lesson,input.studentId());
   hasApprovedLeave=false;
  }
  String offlineLeaveSql=("EXCUSED".equals(input.status())&&!hasApprovedLeave&&OfflineLeaveState.ready(db))
      ?",offline_leave_state='CONFIRMED'":OfflineLeaveState.clear(db);
  db.update("UPDATE teaching_attendance SET status=?"+AttendancePeriods.clear(db)
      +AttendanceCheckInOrigin.clear(db)+offlineLeaveSql+BulkWriteToken.clear(db)+" WHERE lesson_id=? AND student_id=?",input.status(),lesson,input.studentId());
  if(!traceless){
   db.update("INSERT INTO teaching_attendance_audit VALUES(?,?,?,?,?,?,?,?,?)",input.requestId(),school,lesson,input.studentId(),actor,row.get("status"),input.status(),input.reason().trim(),Timestamp.from(clock.instant()));
  }
  if(db.update("UPDATE teaching_lessons SET revision=revision+1,finalized=CASE WHEN ?='UNKNOWN' THEN FALSE ELSE finalized END WHERE id=? AND school_id=? AND revision=?",input.status(),lesson,school,input.revision())!=1)throw error(409,"记录已更新");
  if ("UNKNOWN".equals(input.previousStatus())) CheckInRoundStore.closeIfNoPending(db,school,lesson,rostered,clock.instant());
 }
}
