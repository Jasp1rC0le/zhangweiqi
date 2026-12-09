package com.campusai.teaching;

import com.campusai.timetable.AcademicClassNames;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** Counts are student-lesson occurrences. UNKNOWN and future lessons never imply absence. */
@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class TeachingAnalyticsService {
 private final JdbcTemplate db;private final TeachingService teaching;private final boolean intake;
 public TeachingAnalyticsService(JdbcTemplate db,TeachingService teaching,@Value("${app.teaching.intake-enabled:false}")boolean intake){this.db=db;this.teaching=teaching;this.intake=intake;}
 public record Filter(String view,LocalDate from,LocalDate to,String classId,String lessonId,String studentId,String teacherKey,String course,boolean extended,String leaveType,String semester,boolean allowEmptySubject,String courseId,String majorClassId){
  public Filter(String view,LocalDate from,LocalDate to,String classId,String lessonId,String studentId,String teacherKey,String course,boolean extended,String leaveType,String semester,boolean allowEmptySubject,String courseId){this(view,from,to,classId,lessonId,studentId,teacherKey,course,extended,leaveType,semester,allowEmptySubject,courseId,null);}
  public Filter(String view,LocalDate from,LocalDate to,String classId,String lessonId,String studentId,String teacherKey,String course,boolean extended,String leaveType,String semester,boolean allowEmptySubject){this(view,from,to,classId,lessonId,studentId,teacherKey,course,extended,leaveType,semester,allowEmptySubject,null);}
  public Filter withCourseId(String value){return new Filter(view,from,to,classId,lessonId,studentId,teacherKey,course,extended,leaveType,semester,allowEmptySubject,value,majorClassId);}
  public Filter withMajorClassId(String value){return new Filter(view,from,to,classId,lessonId,studentId,teacherKey,course,extended,leaveType,semester,allowEmptySubject,courseId,value);}
  public Filter(String view,LocalDate from,LocalDate to,String classId,String lessonId,String studentId,String teacherKey,String course,boolean extended,String leaveType,String semester){
   this(view,from,to,classId,lessonId,studentId,teacherKey,course,extended,leaveType,semester,false);
  }
  public Filter(String view,LocalDate from,LocalDate to,String classId,String lessonId,String studentId,String teacherKey,String course){this(view,from,to,classId,lessonId,studentId,teacherKey,course,false,"ALL","");}
  public Filter(String view,LocalDate from,LocalDate to,String classId,String lessonId,String studentId,String teacherKey){this(view,from,to,classId,lessonId,studentId,teacherKey,null);}
  public Filter(String view,LocalDate from,LocalDate to,String classId,String lessonId,String studentId){this(view,from,to,classId,lessonId,studentId,null,null);}
 }

 private static ResponseStatusException error(int code,String text){return new ResponseStatusException(HttpStatus.valueOf(code),text);}
 private static final String BASE=" FROM teaching_lessons l JOIN teaching_courses c ON c.id=l.course_id AND c.school_id=l.school_id JOIN teaching_attendance a ON a.lesson_id=l.id JOIN teaching_attendance_scopes r ON r.lesson_id=a.lesson_id AND r.student_id=a.student_id AND r.school_id=l.school_id JOIN teaching_classes b ON b.id=r.admin_class_id AND b.school_id=r.school_id JOIN teaching_students s ON s.id=a.student_id AND s.school_id=l.school_id ";
 private static final List<String> COUNT_FIELDS=List.of("expected","marked","absent","unmarked","on_time","late","excused","early_leave");
 private static final String TOTALS="COUNT(*) AS expected,SUM(CASE WHEN a.status<>'UNKNOWN' THEN 1 ELSE 0 END) AS marked,SUM(CASE WHEN a.status='ABSENT' THEN 1 ELSE 0 END) AS absent,SUM(CASE WHEN a.status='UNKNOWN' THEN 1 ELSE 0 END) AS unmarked,SUM(CASE WHEN a.status='ON_TIME' THEN 1 ELSE 0 END) AS on_time,SUM(CASE WHEN a.status='LATE' THEN 1 ELSE 0 END) AS late,SUM(CASE WHEN a.status='EXCUSED' THEN 1 ELSE 0 END) AS excused,SUM(CASE WHEN a.status='EARLY_LEAVE' THEN 1 ELSE 0 END) AS early_leave";
 private static final String PEOPLE_TOTALS="COUNT(DISTINCT a.student_id) AS expected,"
     +"COUNT(DISTINCT CASE WHEN a.status<>'UNKNOWN' THEN a.student_id END) AS marked,"
     +"COUNT(DISTINCT CASE WHEN a.status='ABSENT' THEN a.student_id END) AS absent,"
     +"COUNT(DISTINCT CASE WHEN a.status='LATE' THEN a.student_id END) AS late,"
     +"COUNT(DISTINCT CASE WHEN a.status='EXCUSED' THEN a.student_id END) AS excused,"
     +"COUNT(DISTINCT CASE WHEN a.status='UNKNOWN' THEN a.student_id END) AS unmarked,"
     +"COUNT(DISTINCT CASE WHEN a.status='ON_TIME' THEN a.student_id END) AS on_time,"
     +"COUNT(DISTINCT CASE WHEN a.status='EARLY_LEAVE' THEN a.student_id END) AS early_leave";
 private List<Map<String,Object>> rows(String sql,Object...args){return db.queryForList(sql,args).stream().map(row->{Map<String,Object> result=new LinkedHashMap<>();row.forEach((k,v)->result.put(k.toLowerCase(Locale.ROOT),v instanceof Timestamp t?t.toInstant().toString():v instanceof java.sql.Date d?d.toLocalDate().toString():v));return result;}).toList();}
 private long number(Map<String,Object> row,String field){Object value=row.get(field);if(value==null)return 0;if(!(value instanceof Number n))throw error(503,"统计数据格式异常，未替换为零");return n.longValue();}
 private Map<String,Object> metrics(Map<String,Object> row){var copy=new LinkedHashMap<>(row);for(String field:COUNT_FIELDS)copy.put(field,number(row,field));long marked=number(row,"marked"),absent=number(row,"absent");copy.put("absence_rate",marked==0?null:Math.round(absent*1000.0/marked)/10.0);return copy;}
 String teacherLabel(){
  String account="(SELECT COALESCE(NULLIF(u.nickname,''),u.username) FROM users u WHERE u.id=c.teacher_id AND u.school_id=c.school_id)";
  return "COALESCE("+(intake?TeachingService.PUBLISHED_TEACHER_LABEL+",":"")+account+",'任课账号待绑定')";
 }
 String teachingCode(){
  return intake?"(SELECT CASE WHEN COUNT(DISTINCT i.teaching_code)=1 THEN MIN(NULLIF(TRIM(i.teaching_code),'')) END"
      +" FROM teaching_intake_candidates i WHERE i.school_id=c.school_id AND i.published_course_id=c.id)":"NULL";
 }
 String teacherKey(){
  String account="CASE WHEN c.teacher_id IS NOT NULL THEN CONCAT('account:',c.teacher_id) END",unassigned="CONCAT('unassigned:',c.id)";
  // Bound accounts are authoritative across both imported and manually created courses.
  String profile="(SELECT CONCAT('profile:',staff.id) FROM teaching_source_publications p JOIN teaching_intake_candidates candidate ON candidate.id=p.candidate_id AND candidate.school_id=p.school_id JOIN teaching_staff_candidates staff ON staff.school_id=candidate.school_id AND staff.kind='TEACHER' AND staff.label=candidate.teacher_label WHERE p.course_id=c.id AND p.school_id=c.school_id)";
  return "COALESCE("+account+","+(intake?profile+",":"")+unassigned+")";
 }

 TeachingService.AnalyticsAccess access(long actor,Filter f){
  if(f==null)throw error(400,"统计范围无效");
  var a=teaching.analyticsAccess(actor,f.view,f.from,f.to,f.classId,f.lessonId,f.studentId,f.extended?366:31);
  if (f.majorClassId != null && !f.majorClassId.isBlank()) {
   var args = new ArrayList<>(a.arguments());
   String where = a.where() + majorConstraint(actor, f.view, f.majorClassId, args);
   a = new TeachingService.AnalyticsAccess(a.school(), where, List.copyOf(args), a.now());
  }
  if(f.courseId!=null&&!f.courseId.isBlank()){
   try{if(!UUID.fromString(f.courseId).toString().equals(f.courseId))throw new IllegalArgumentException();}catch(IllegalArgumentException invalid){throw error(400,"课程范围无效");}
   var allowed=teaching.analyticsCatalogAccess(actor,f.view);var allowedArgs=new ArrayList<>(allowed.arguments());allowedArgs.add(f.courseId);
   if(db.queryForList("SELECT c.id"+BASE+allowed.where()+" AND c.id=? LIMIT 1",String.class,allowedArgs.toArray()).isEmpty())throw error(404,"课程不存在或不在授权范围");
   var arguments=new ArrayList<>(a.arguments());arguments.add(f.courseId);a=new TeachingService.AnalyticsAccess(a.school(),a.where()+" AND c.id=?",List.copyOf(arguments),a.now());
  }
  if(f.course!=null&&!f.course.isBlank()){if(f.course.length()>100)throw error(400,"课程名称过长");var arguments=new ArrayList<>(a.arguments());arguments.add("%"+f.course.trim().replace("!","!!").replace("%","!%").replace("_","!_")+"%");a=new TeachingService.AnalyticsAccess(a.school(),a.where()+" AND c.name LIKE ? ESCAPE '!'",List.copyOf(arguments),a.now());}
  if(f.semester!=null&&!f.semester.isBlank()){if(f.semester.length()>100)throw error(400,"学期无效");var arguments=new ArrayList<>(a.arguments());arguments.add(f.semester);a=new TeachingService.AnalyticsAccess(a.school(),a.where()+" AND c.semester=?",List.copyOf(arguments),a.now());}
  if(f.leaveType!=null&&!f.leaveType.equals("ALL")){if(!LeaveTypes.VALUES.contains(f.leaveType))throw error(400,"请假分类无效");if(!LeaveTypes.ready(db))throw error(503,"请假分类尚未启用");var arguments=new ArrayList<>(a.arguments());arguments.add(f.leaveType);a=new TeachingService.AnalyticsAccess(a.school(),a.where()+" AND a.status='EXCUSED' AND COALESCE((SELECT lr.leave_type FROM teaching_attendance_requests lr WHERE lr.lesson_id=l.id AND lr.student_id=a.student_id AND lr.school_id=l.school_id AND lr.request_kind IN ('LEAVE','LEAVE_APPEAL') AND lr.status='APPROVED' ORDER BY lr.reviewed_at DESC,lr.id LIMIT 1),'UNSPECIFIED')=?",List.copyOf(arguments),a.now());}
  boolean teacher=f.teacherKey!=null&&!f.teacherKey.isBlank();
  if(teacher){if(!f.teacherKey.matches("(?:account:[1-9][0-9]{0,18}|(?:profile|unassigned):[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})"))throw error(400,"教师范围无效");var args=new ArrayList<>(a.arguments());args.add(f.teacherKey);a=new TeachingService.AnalyticsAccess(a.school(),a.where()+" AND "+teacherKey()+"=?",List.copyOf(args),a.now());}
  if((f.lessonId!=null&&!f.lessonId.isBlank()||!f.allowEmptySubject&&(teacher||f.studentId!=null&&!f.studentId.isBlank()))
      &&db.queryForList("SELECT l.id"+BASE+a.where()+" LIMIT 1",String.class,a.arguments().toArray()).isEmpty())
   throw error(404,"记录不存在或不在授权范围");
  return a;
 }
 public List<TeachingService.ClassOption> options(long actor,String view){return teaching.analyticsClasses(actor,view);}
 public record ScopeClass(String id, String name, String college, String major) {}
 public List<ScopeClass> scopeOptions(long actor, String view) {
  return options(actor, view).stream().map(row ->
          new ScopeClass(row.id(), row.name(), row.college(), AcademicClassNames.majorName(row.name()))).toList();
 }
 private List<TeachingService.ClassOption> majorClasses(List<TeachingService.ClassOption> classes, String id) {
  try {
   if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException();
  } catch (IllegalArgumentException invalid) {
   throw error(400, "专业范围无效");
  }
  var anchor = classes.stream().filter(row -> row.id().equals(id)).findFirst()
          .orElseThrow(() -> error(404, "专业不存在或不在授权范围"));
  String major = AcademicClassNames.majorName(anchor.name());
  if (major.isEmpty()) throw error(404, "专业不存在或不在授权范围");
  return classes.stream().filter(row -> row.college().equals(anchor.college())
          && AcademicClassNames.majorName(row.name()).equals(major)).toList();
 }
 List<TeachingService.ClassOption> answerClasses(long actor, String view, String classId, String majorClassId) {
  var allowed = options(actor, view);
  if (majorClassId != null && !majorClassId.isBlank()) {
   allowed = majorClasses(allowed, majorClassId);
  }
  return allowed.stream().filter(row -> classId == null || classId.isBlank() || row.id().equals(classId)).toList();
 }
 String majorConstraint(long actor, String view, String majorClassId, List<Object> args) {
  if (majorClassId == null || majorClassId.isBlank()) return "";
  var ids = majorClasses(options(actor, view), majorClassId).stream().map(TeachingService.ClassOption::id).toList();
  args.addAll(ids);
  return " AND r.admin_class_id IN (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")";
 }
 void requireAnswerScope(long actor,Filter filter){access(actor,filter);}
 record AnswerSubject(String key,String label,String studentNumber){}
 List<AnswerSubject> answerSubjects(long actor,Filter filter,boolean teacher,String text,boolean mentioned){
  var scope=teaching.analyticsCatalogAccess(actor,filter.view());
  var args=new ArrayList<>(scope.arguments());
  String where=scope.where()+subjectConstraint("r.admin_class_id",filter.classId(),args)
     +subjectConstraint("l.id",filter.lessonId(),args)+subjectConstraint("s.id",filter.studentId(),args)
     +subjectConstraint(teacherKey(),filter.teacherKey(),args)+subjectConstraint("c.id",filter.courseId(),args)
     +majorConstraint(actor,filter.view(),filter.majorClassId(),args);
  if(filter.course()!=null&&!filter.course().isBlank()){
   where+=" AND c.name LIKE ? ESCAPE '!'";
   args.add("%"+filter.course().replace("!","!!").replace("%","!%").replace("_","!_")+"%");
  }
  String key=teacher?teacherKey():"s.id",label=teacher?teacherLabel():"s.name";
  if(teacher)where+=" AND "+key+" NOT LIKE 'unassigned:%'";
  String normalized="LOWER(REPLACE("+label+",' ',''))";
  String needle=text.toLowerCase(Locale.ROOT).replace(" ","");
  if(mentioned){
   where+=" AND CHAR_LENGTH("+label+")>=2 AND LOCATE("+normalized+",?)>0";
   args.add(needle);
  }else{
   where+=" AND (LOCATE(?,"+normalized+")>0";
   args.add(needle);
   if(!teacher){where+=" OR LOCATE(?,LOWER(s.student_number))>0";args.add(needle);}
   where+=")";
  }
  String number=teacher?"NULL":"s.student_number";
  return db.query("SELECT DISTINCT "+key+" AS subject_key,"+label+" AS subject_label,"+number+" AS subject_number"
    +BASE+where+" ORDER BY subject_label,subject_key LIMIT 51",
    (row,n)->new AnswerSubject(row.getString(1),row.getString(2),row.getString(3)),args.toArray());
 }
 private static String subjectConstraint(String column,String value,List<Object> args){
  if(value==null||value.isBlank())return "";
  args.add(value);
  return " AND "+column+"=?";
 }
 public Map<String,Object> overview(long actor,Filter f){
  return overview(actor,f,false);
 }
 public Map<String,Object> dashboard(long actor,Filter f){
  return overview(actor,f,true);
 }
 private Map<String,Object> overview(long actor,Filter f,boolean dashboard){
  var a=access(actor,f);var args=new ArrayList<>(a.arguments());args.add(Timestamp.from(a.now()));String eligible=a.where()+" AND l.starts_at<=?";
  var summary=metrics(rows("SELECT "+TOTALS+",COUNT(DISTINCT l.id) AS lessons,COUNT(DISTINCT a.student_id) AS students"+BASE+eligible,args.toArray()).get(0));
  var classes=rows("SELECT b.id AS class_id,b.name AS class_name,"+TOTALS+BASE+eligible+" GROUP BY b.id,b.name ORDER BY b.name,b.id",args.toArray()).stream().map(this::metrics).toList();
  var daily=rows("SELECT CAST(l.starts_at AS DATE) AS statistic_day,"+TOTALS+BASE+eligible+" GROUP BY CAST(l.starts_at AS DATE) ORDER BY statistic_day",args.toArray());
  Map<LocalDate,Map<String,Object>> byDay=new HashMap<>();
  for(var day:daily)byDay.put(LocalDate.parse(String.valueOf(day.remove("statistic_day"))),day);
  boolean weekly=dashboard&&f.to.isAfter(f.from.plusDays(30));
  var trend=new ArrayList<Map<String,Object>>();
  for(var first=f.from;!first.isAfter(f.to);){
   var last=weekly?first.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)):first;
   if(last.isAfter(f.to))last=f.to;
   var counts=new LinkedHashMap<String,Object>();
   counts.put("day",first.toString());
   if(weekly)counts.put("to",last.toString());
   for(String field:COUNT_FIELDS){
    long sum=0;
    for(var day=first;!day.isAfter(last);day=day.plusDays(1)){
     var row=byDay.get(day);
     if(row!=null)sum+=number(row,field);
    }
    counts.put(field,sum);
   }
   trend.add(metrics(counts));
   first=last.plusDays(1);
  }
  var result=new LinkedHashMap<String,Object>(Map.of("summary",summary,"classes",classes,"trend",trend,"from",f.from.toString(),"to",f.to.toString(),"denominator","MARKED_STUDENT_LESSONS","futureExcluded",true));
  if(dashboard)result.put("trendUnit",weekly?"WEEK":"DAY");
  if(dashboard&&!Objects.toString(f.semester,"").isBlank())result.put("semester",f.semester);
  return result;
 }
 Map<String,Object> peopleOverview(long actor,Filter f){
  var a=access(actor,f);var args=new ArrayList<>(a.arguments());args.add(Timestamp.from(a.now()));
  var counts=rows("SELECT "+PEOPLE_TOTALS+BASE+a.where()+" AND l.starts_at<=?",args.toArray()).get(0);
  return Map.of("summary",counts,"from",f.from.toString(),"to",f.to.toString(),"futureExcluded",true);
 }
 record AbsenceHours(long known,int unknownLessons) {}
 AbsenceHours absenceHours(long actor,Filter filter){
  var scope=access(actor,filter);
  var args=new ArrayList<>(scope.arguments());
  args.add(Timestamp.from(scope.now()));
  var periods=db.query("SELECT l.school_id,l.starts_at,l.ends_at,"
    +AttendancePeriods.projection(AttendancePeriods.ready(db))+BASE+scope.where()
    +" AND l.starts_at<=? AND a.status='ABSENT' LIMIT 100001",
    (row,index)->AttendanceRegisterService.missedPeriods(row,AttendancePeriods.scheduled(row.getLong("school_id"),
      row.getTimestamp("starts_at").toInstant(),row.getTimestamp("ends_at").toInstant())),args.toArray());
  if(periods.size()>100000)throw error(413,"缺勤记录过多，请缩小查询范围");
  long known=0;
  int unknown=0;
  for(Integer value:periods){
   if(value==null)unknown++;
   else known+=value;
  }
  return new AbsenceHours(known,unknown);
 }
 private Map<String,Object> page(List<Map<String,Object>> items,int page,int total,int size){int pages=(total+size-1)/size;if(page>0&&page>=pages)throw error(400,"统计页已变化，请返回第一页");return Map.of("items",items,"page",page,"total",total,"totalPages",pages,"size",size);}
 public Map<String,Object> lessons(long actor, Filter f, int page) {
  return lessons(actor, f, page, false);
 }
 public Map<String,Object> lessons(long actor, Filter f, int page, boolean startedOnly) {
  if (page < 0 || page > 10000) throw error(400, "页码无效");
  var a = access(actor, f);
  var args = new ArrayList<>(a.arguments());
  String where = a.where();
  if (startedOnly) {
   where += " AND l.starts_at<=?";
   args.add(Timestamp.from(a.now()));
  }
  int total = db.queryForObject("SELECT COUNT(*) FROM (SELECT l.id,r.admin_class_id"
   + BASE + where + " GROUP BY l.id,r.admin_class_id) grouped_rows", Integer.class, args.toArray());
  args.add(page * 20);
  String teacher = teacherLabel();
  var list = rows("SELECT l.id AS lesson_id,r.admin_class_id AS class_id,b.name AS class_name,c.name AS course,c.room,"
   + teacher + " AS teacher,l.starts_at,l.ends_at,l.finalized," + TOTALS + BASE + where
   + " GROUP BY l.id,r.admin_class_id,b.name,c.id,c.name,c.room,c.teacher_id,c.school_id,l.starts_at,l.ends_at,l.finalized"
   + " ORDER BY l.starts_at DESC,l.id,r.admin_class_id LIMIT 20 OFFSET ?", args.toArray()).stream().map(this::metrics).toList();
  for (var row : list) {
   boolean started = !java.time.Instant.parse((String) row.get("starts_at")).isAfter(a.now());
   row.put("started", started);
   if (!started) row.put("absence_rate", null);
  }
  return page(list, page, total, 20);
 }
 public Map<String,Object> teachers(long actor,Filter f,int page){
  if(page<0||page>10000)throw error(400,"页码无效");var a=access(actor,f);var args=new ArrayList<>(a.arguments());args.add(Timestamp.from(a.now()));
  String scoped=" FROM (SELECT "+teacherKey()+" AS teacher_key,"+teacherLabel()+" AS teacher,a.status,l.id AS lesson_id,r.admin_class_id"+BASE+a.where()+" AND l.starts_at<=?) a";
  int total=db.queryForObject("SELECT COUNT(DISTINCT a.teacher_key)"+scoped,Integer.class,args.toArray());args.add(page*50);
  var list=rows("SELECT a.teacher_key,MIN(a.teacher) AS teacher,COUNT(DISTINCT a.lesson_id) AS lessons,COUNT(DISTINCT a.admin_class_id) AS classes,"+TOTALS+scoped+" GROUP BY a.teacher_key ORDER BY absent DESC,teacher,a.teacher_key LIMIT 50 OFFSET ?",args.toArray()).stream().map(this::metrics).toList();
  return page(list,page,total,50);
 }
 public Map<String,Object> students(long actor,Filter f,int page){return students(actor,f,page,"");}
 public Map<String,Object> students(long actor,Filter f,int page,String search){if(page<0||page>10000)throw error(400,"页码无效");var a=access(actor,f);var args=new ArrayList<>(a.arguments());args.add(Timestamp.from(a.now()));String eligible=a.where()+" AND l.starts_at<=?";
  String text=search==null?"":search.trim();if(text.length()>100)throw error(400,"查询内容过长");
  if(!text.isEmpty()){String literal="%"+text.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";eligible+=" AND (LOWER(s.name) LIKE ? ESCAPE '!' OR LOWER(s.student_number) LIKE ? ESCAPE '!')";args.add(literal);args.add(literal);}
  int total=db.queryForObject("SELECT COUNT(DISTINCT a.student_id)"+BASE+eligible,Integer.class,args.toArray());args.add(page*50);
  var list=rows("SELECT a.student_id,s.name AS student_name,s.student_number,"+TOTALS+BASE+eligible+" GROUP BY a.student_id,s.name,s.student_number ORDER BY absent DESC,s.student_number,a.student_id LIMIT 50 OFFSET ?",args.toArray()).stream().map(this::metrics).toList();return page(list,page,total,50);
 }
 /** Bounded question-oriented breakdown; every path shares the normal analytics boundary. */
 public Map<String,Object> answerRows(long actor,Filter f,String group,String metric){
  return answerRows(actor,f,group,metric,false,false,false,20,false);
 }
 Map<String,Object> answerRows(long actor,Filter f,String group,String metric,boolean combined,boolean ranked,boolean ascending,int limit,boolean people){
  if(limit<1||limit>20)throw error(400,"统计条数超出范围");
  boolean rate=metric.equals("ABSENCE_RATE");
  String field=switch(metric){case "ABSENT"->"absent";case "ABSENCE_RATE"->"absence_rate";case "LATE"->"late";case "EARLY_LEAVE"->"early_leave";case "EXCUSED"->"excused";case "UNKNOWN"->"unmarked";case "ON_TIME"->"on_time";case "ALL"->"marked";default->throw error(400,"统计指标无效");};
  var a=access(actor,f);var args=new ArrayList<>(a.arguments());args.add(Timestamp.from(a.now()));String where=a.where()+" AND l.starts_at<=?";
  String key,label,extra="";
  switch(group){
   case "SUMMARY"->{return Map.of("rows",List.of(),"rowTotal",0,"truncated",false);}
   case "CLASSES"->{key="b.id,b.name";label="b.name";}
   case "STUDENTS"->{key="s.id,s.name";label="s.name";}
   case "TEACHERS"->{key="teacher_key";label="MIN(teacher_name)";}
   case "COURSES"->{key="c.id,c.name";label="CASE WHEN COUNT(DISTINCT b.id)=1 THEN CONCAT(c.name,' · ',MIN(b.name)) ELSE c.name END";}
   case "LESSONS"->{key="l.id,l.starts_at,c.name,b.id,b.name";label="CONCAT(c.name,' · ',b.name,' · ',l.starts_at)";extra=",l.starts_at AS starts_at";}
   case "TREND"->{key="CAST(l.starts_at AS DATE)";label="CAST(l.starts_at AS DATE)";}
   default->throw error(400,"统计维度无效");
  }
  String totals=people?PEOPLE_TOTALS:TOTALS;
  String grouped;
  if(group.equals("TEACHERS"))grouped="SELECT "+label+" AS label,"+totals+" FROM (SELECT "+teacherKey()+" AS teacher_key,"+teacherLabel()+" AS teacher_name,a.status,a.student_id"+BASE+where+") a GROUP BY "+key;
  else grouped="SELECT "+label+" AS label,"+totals+extra+BASE+where+" GROUP BY "+key;
  String condition=combined||metric.equals("ALL")?"":rate||ascending&&!metric.equals("UNKNOWN")?" WHERE marked>0":" WHERE "+field+">0";
  String selected=" FROM ("+grouped+") answer_rows"+condition;
  int total=db.queryForObject("SELECT COUNT(*)"+selected,Integer.class,args.toArray());
  String direction=ascending?" ASC":" DESC";
  String order=group.equals("TREND")&&!ranked?"label":rate?"CASE WHEN marked=0 THEN 1 ELSE 0 END,(1.0*absent/NULLIF(marked,0))"+direction+",label"
      :group.equals("LESSONS")&&!ranked?"starts_at DESC,label":field+direction+",label";
  var result=rows("SELECT *"+selected+" ORDER BY "+order+" LIMIT "+limit,args.toArray()).stream().map(this::metrics).toList();
  for(var row:result)row.put("value",row.get(field));
  return Map.of("rows",result,"rowTotal",total,"truncated",total>limit);
 }

 record EntitySelection(Filter filter, String grouping, String metric) {}
 record EntityMatches(int total, List<String> labels) {}
 private record EntitySql(String sql,List<Object> args) {}
 private EntitySql positiveEntities(long actor,EntitySelection condition){
  var scope=access(actor,condition.filter());
  String key,label;
  switch(condition.grouping()){
   case "STUDENTS" -> {key="s.id";label="CONCAT(s.name,' · ',b.name)";}
   case "CLASSES" -> {key="b.id";label="b.name";}
   case "COURSES" -> {key="c.id";label="c.name";}
   case "TEACHERS" -> {key=teacherKey();label=teacherLabel();}
   default -> throw error(400,"名单交叉查询需要相同的学生、班级、课程或教师维度");
  }
  if(!Set.of("ABSENT","LATE","EARLY_LEAVE","EXCUSED","ON_TIME","UNKNOWN").contains(condition.metric()))
   throw error(400,"名单交叉查询需要明确的考勤状态");
  var args=new ArrayList<Object>(scope.arguments());args.add(Timestamp.from(scope.now()));args.add(condition.metric());
  String selected="SELECT "+key+" AS entity_key,"+label+" AS display_label"+BASE+scope.where()+" AND l.starts_at<=? AND a.status=?";
  return new EntitySql("SELECT entity_key,MIN(display_label) AS entity_label FROM ("+selected+") scoped_entities GROUP BY entity_key",args);
 }
 @org.springframework.transaction.annotation.Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ,timeout=10)
 public EntityMatches compareEntities(long actor,EntitySelection first,EntitySelection second,boolean onlyFirst){
  if(!first.grouping().equals(second.grouping())||!first.filter().view().equals(second.filter().view()))
   throw error(400,"请用同一授权视角和同类对象比较名单");
  var a=positiveEntities(actor,first);var b=positiveEntities(actor,second);
  String sql="SELECT lhs.entity_label AS label,COUNT(*) OVER() AS matched FROM ("+a.sql()+") lhs "
       +(onlyFirst?"LEFT JOIN ":"JOIN ")+"("+b.sql()+") rhs ON rhs.entity_key=lhs.entity_key "
       +(onlyFirst?"WHERE rhs.entity_key IS NULL ":"")+"ORDER BY lhs.entity_label,lhs.entity_key LIMIT 20";
  var args=new ArrayList<Object>(a.args());args.addAll(b.args());
  var found=rows(sql,args.toArray());
  return new EntityMatches(found.isEmpty()?0:((Number)found.get(0).get("matched")).intValue(),found.stream().map(row->Objects.toString(row.get("label"))).toList());
 }


}
