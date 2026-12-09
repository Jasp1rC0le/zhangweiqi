package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** One authorized source for the record finder, semester matrix, export and assistant. */
@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class AttendanceRegisterService {
 private final JdbcTemplate db;private final TeachingService teaching;private final Clock clock;private final TeachingAnalyticsService analytics;
 private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");private static final int MAX_ROWS=100000;
 @Autowired public AttendanceRegisterService(JdbcTemplate db,TeachingService teaching,TeachingAnalyticsService analytics){this(db,teaching,Clock.systemUTC(),analytics);}
 public AttendanceRegisterService(JdbcTemplate db,TeachingService teaching,Clock clock){this(db,teaching,clock,new TeachingAnalyticsService(db,teaching,false));}
 public AttendanceRegisterService(JdbcTemplate db,TeachingService teaching,Clock clock,TeachingAnalyticsService analytics){this.db=db;this.teaching=teaching;this.clock=clock;this.analytics=analytics;}
 public record Filter(String view,LocalDate from,LocalDate to,String semester,String classId,String courseId,List<String> lessonIds,String status,String leaveType,String search,boolean includeFuture){}
 public record Course(String id,String name,String semester,String teacher,String className,LocalDate from,LocalDate to){}
 public record Semester(String name,LocalDate from,LocalDate to){}
 public record Catalog(List<TeachingService.ClassOption> classes,List<Course> courses,List<Semester> semesters,String currentSemester){}
 public record Row(String lessonId,String courseId,String course,String semester,String teacher,String classId,String className,String college,String studentId,String studentNumber,String studentName,Instant startsAt,Instant endsAt,String status,String leaveType,boolean started,boolean finalized,LocalDate firstMonday,Integer absenceHours,String offlineLeaveState){}
 public record Snapshot(Filter filter,List<Row> rows,Map<String,Long> summary,String scope,Instant asOf){}
 public record CourseAbsence(String courseId,String course,int missedHours,Integer scheduledHours,int unknownAbsentLessons,Integer exceededDenominator){}
 public record AbsenceWarnings(String semester,int missedHours,int unknownAbsentLessons,List<Integer> reachedThresholds,
                               Integer nextThreshold,List<CourseAbsence> courses,int unmarkedLessons){}
 public record AbsenceFilter(String view,LocalDate from,LocalDate to,String semester,String classId,String courseId,String search){}
 public record AbsenceCriteria(Integer minimumHours,Integer courseDenominator,Boolean either,Boolean inclusiveRatio,Integer courseNumerator){
  public AbsenceCriteria(Integer minimumHours,Integer courseDenominator,Boolean either){this(minimumHours,courseDenominator,either,false,null);}
  public AbsenceCriteria(Integer minimumHours,Integer courseDenominator,Boolean either,Boolean inclusiveRatio){this(minimumHours,courseDenominator,either,inclusiveRatio,null);}
  public AbsenceCriteria {
   courseNumerator=courseDenominator==null?null:courseNumerator==null?1:courseNumerator;
   if(minimumHours!=null&&(minimumHours<1||minimumHours>10000)||courseDenominator!=null&&(courseDenominator<1||courseDenominator>10000||courseNumerator<1||courseNumerator>courseDenominator))
    throw error(400,"课时或课程比例无效，请使用大于0且不超过100%的比例");
   if(courseDenominator!=null){int a=courseNumerator,b=courseDenominator;while(b!=0){int r=a%b;a=b;b=r;}courseNumerator/=a;courseDenominator/=a;}
   either=Boolean.TRUE.equals(either)&&minimumHours!=null&&courseDenominator!=null;
   inclusiveRatio=Boolean.TRUE.equals(inclusiveRatio)&&courseDenominator!=null;
  }
  public boolean filtered(){return minimumHours!=null||courseDenominator!=null;}
 }
 public record PersonAbsence(String studentId,String name,String studentNumber,String className,int missedHours,int absentLessons,
                             int unknownAbsenceRecords,List<CourseAbsence> courses){}
 public record AbsenceReport(String scope,LocalDate from,LocalDate to,String semester,AbsenceCriteria criteria,
                             List<PersonAbsence> items,int page,int total,int totalPages,int unknownAbsenceRecords,int unknownSchedules,int totalHours){}
 public record AbsenceRecord(String lessonId,String course,String className,Instant startsAt,Integer absenceHours){}
 public record AbsenceRecords(List<AbsenceRecord> items,int page,int total,int totalPages){}
 public record CourseHoursResult(String courseId,String course,int hours,Integer scheduledHours,int unknownHourRecords){}
 public record PersonHoursResult(String studentId,String name,String studentNumber,String className,int hours,int lessons,
                                 int unknownHourRecords,List<CourseHoursResult> courses){}
 public record HoursReport(String scope,LocalDate from,LocalDate to,String semester,AbsenceCriteria criteria,
                          List<PersonHoursResult> items,int page,int total,int totalPages,int unknownHourRecords,int unknownSchedules,int totalHours){}
 public record HourRecord(String lessonId,String course,String className,Instant startsAt,Integer hours){}
 public record HourRecords(List<HourRecord> items,int page,int total,int totalPages){}
 record AbsenceFocus(String lessonId,String studentId,String teacherKey,String courseName,boolean allowEmptySubject,String majorClassId){
  AbsenceFocus(String lessonId,String studentId,String teacherKey,String courseName,boolean allowEmptySubject){
   this(lessonId,studentId,teacherKey,courseName,allowEmptySubject,null);
  }
  AbsenceFocus(String lessonId,String studentId,String teacherKey,String courseName){this(lessonId,studentId,teacherKey,courseName,false);}
 }
 private static final AbsenceFocus ALL_ABSENCE_FOCUS=new AbsenceFocus(null,null,null,null);
 private static final int ABSENCE_PAGE_SIZE=20;
 private record CourseOrigin(String courseId,String teachingCode){}
 private record CourseOccurrence(String courseId,String teachingCode,String course,Instant startsAt,boolean started,
                                 Integer scheduled,Integer missed,boolean absent,boolean unmarked,
                                 AbsenceRecord absenceRecord,HourRecord recordedLeave){}
 record UpcomingCourseLesson(Instant startsAt,Integer hours){}
 record RecordedLeaveHours(int hours,int unknownLessons,int lessons){}
 record CourseAbsenceSnapshot(AbsenceWarnings warnings,Map<String,List<AbsenceRecord>> recordsByCourse,
                              Map<String,Integer> unmarkedByCourse,Map<String,List<HourRecord>> leaveByCourse,
                              Map<String,UpcomingCourseLesson> upcomingByCourse){
  AbsenceRecords recordsFor(List<CourseAbsence> courses){
   var rows=courses.stream().flatMap(course->recordsByCourse.getOrDefault(course.courseId(),List.of()).stream())
       .sorted(Comparator.comparing(AbsenceRecord::startsAt).reversed().thenComparing(AbsenceRecord::lessonId)).toList();
   return new AbsenceRecords(absencePage(rows,0),0,rows.size(),absencePages(rows.size()));
  }
  int unmarkedFor(List<CourseAbsence> courses){
   return courses.stream().mapToInt(course->unmarkedByCourse.getOrDefault(course.courseId(),0)).sum();
  }
  RecordedLeaveHours leaveFor(List<CourseAbsence> courses){
   int hours=0,unknown=0,lessons=0;
   for(var course:courses){
    var rows=leaveByCourse.getOrDefault(course.courseId(),List.of());
    lessons+=rows.size();
    for(var row:rows){
     if(row.hours()==null)unknown++;
     else hours+=row.hours();
    }
   }
   return new RecordedLeaveHours(hours,unknown,lessons);
  }
  HourRecords leaveRecordsFor(List<CourseAbsence> courses){
   var rows=courses.stream().flatMap(course->leaveByCourse.getOrDefault(course.courseId(),List.of()).stream())
       .sorted(Comparator.comparing(HourRecord::startsAt).reversed().thenComparing(HourRecord::lessonId)).toList();
   return new HourRecords(absencePage(rows,0),0,rows.size(),absencePages(rows.size()));
  }
 }
 public static final List<Integer> SEMESTER_THRESHOLDS=List.of(10,20,30,40,50);
 public static final List<Integer> COURSE_RATIO_DENOMINATORS=List.of(3,4,5);
 private static final String BASE=" FROM teaching_lessons l JOIN teaching_courses c ON c.id=l.course_id AND c.school_id=l.school_id JOIN teaching_attendance a ON a.lesson_id=l.id JOIN teaching_attendance_scopes r ON r.lesson_id=a.lesson_id AND r.student_id=a.student_id AND r.school_id=l.school_id JOIN teaching_classes b ON b.id=r.admin_class_id AND b.school_id=r.school_id JOIN teaching_students s ON s.id=a.student_id AND s.school_id=l.school_id ";
 private static ResponseStatusException error(int status,String text){return new ResponseStatusException(HttpStatus.valueOf(status),text);}
 private static String semesterKey(String value){return value.replace("第一","1").replace("第二","2").replaceAll("[^0-9]","");}
 private static String text(String value){return value==null?"":value.trim();}
 LocalDate today(){return LocalDate.now(clock.withZone(ZONE));}
 private static void uuid(String value){try{if(!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException();}catch(Exception invalid){throw error(400,"课程、班级或课次编号无效");}}
 public Catalog catalog(long user,String view){
  var access=teaching.analyticsCatalogAccess(user,view);var classes=teaching.analyticsClasses(user,view);
  var courses=db.query("SELECT c.id,c.name,c.semester,"+analytics.teacherLabel()+" AS teacher,MIN(b.name) AS class_name,MIN(l.starts_at) AS first_at,MAX(l.starts_at) AS last_at"+BASE+" LEFT JOIN users u ON u.id=c.teacher_id AND u.school_id=c.school_id"+access.where()+" GROUP BY c.id,c.name,c.semester,c.teacher_id,c.school_id,u.nickname,u.username ORDER BY MIN(l.starts_at) DESC,c.name,c.id LIMIT 501",(r,n)->new Course(r.getString("id"),r.getString("name"),r.getString("semester"),r.getString("teacher"),r.getString("class_name"),r.getTimestamp("first_at").toInstant().atZone(ZONE).toLocalDate(),r.getTimestamp("last_at").toInstant().atZone(ZONE).toLocalDate()),access.arguments().toArray());
  if(courses.size()>500)throw error(400,"授权课程超过500门，请联系管理员按学年分段维护课程档案");
  Map<String,Semester> terms=new LinkedHashMap<>();for(var course:courses)terms.compute(course.semester(),(key,old)->old==null?new Semester(key,course.from(),course.to()):new Semester(key,old.from().isBefore(course.from())?old.from():course.from(),old.to().isAfter(course.to())?old.to():course.to()));
  var semesters=terms.values().stream().sorted(Comparator.comparing(Semester::from).reversed()).toList();
  return new Catalog(classes,List.copyOf(courses),semesters,currentSemester(access.school(),semesters,today()));
 }
 private String currentSemester(long school,List<Semester> semesters,LocalDate today){
  String current=semesters.stream().filter(term->!today.isBefore(term.from())&&!today.isAfter(term.to())).map(Semester::name).findFirst().orElse("");
  if(current.isEmpty()&&!semesters.isEmpty()){
   // A student's last class may end before the school's current term ends.
   var schoolTerms=db.queryForList("SELECT c.semester FROM teaching_courses c JOIN teaching_lessons l ON l.course_id=c.id AND l.school_id=c.school_id"
       +" WHERE c.school_id=? AND l.cancelled=FALSE GROUP BY c.semester"
       +" HAVING MIN(l.starts_at)<? AND MAX(l.starts_at)>=? ORDER BY MIN(l.starts_at) DESC,c.semester LIMIT 20",
       String.class,school,Timestamp.from(today.plusDays(1).atStartOfDay(ZONE).toInstant()),Timestamp.from(today.atStartOfDay(ZONE).toInstant()));
   current=semesters.stream().filter(term->schoolTerms.stream().anyMatch(name->sameSemester(name,term.name()))).map(Semester::name).findFirst().orElse("");
  }
  return current;
 }
 public Semester resolveSemester(long user,String view,String requested){
  return resolveSemester(user,view,requested,false);
 }
 private Semester resolveSemester(long user,String view,String requested,boolean leaveApplications){
  if(requested.length()>100)throw error(400,"学期名称过长");
  var access=teaching.analyticsCatalogAccess(user,view);
  boolean schoolTerm=leaveApplications&&TeachingService.isLeaveApproverView(view);
  // Approval is scoped separately to current primary-class grants. A school term
  // still exists for an approver whose class has no captured course rows yet.
  String source=schoolTerm?" FROM teaching_lessons l JOIN teaching_courses c ON c.id=l.course_id AND c.school_id=l.school_id"
    +" WHERE l.school_id=? AND l.cancelled=FALSE":BASE+access.where();
  List<Semester> semesters=db.query(
      "SELECT c.semester,MIN(l.starts_at) AS first_at,MAX(l.starts_at) AS last_at"+source
          +" GROUP BY c.semester ORDER BY first_at DESC,c.semester",
      (row,index)->new Semester(row.getString("semester"),
          row.getTimestamp("first_at").toInstant().atZone(ZONE).toLocalDate(),
          row.getTimestamp("last_at").toInstant().atZone(ZONE).toLocalDate()),
      schoolTerm?new Object[]{access.school()}:access.arguments().toArray());
  LocalDate today=today();
  String name=Set.of("CURRENT","PREVIOUS","RECENT").contains(requested)
      ?semesterName(semesters,currentSemester(access.school(),semesters,today),requested,today):requested;
  if(name.isEmpty())throw error(404,requested.equals("CURRENT")
      ?"没查到覆盖今天的课表。可以问“最近一个学期的考勤”。":"没查到相应的授权学期，可以试试指定日期。");
  return semesters.stream().filter(term->term.name().equals(name)).findFirst()
      .or(()->semesters.stream().filter(term->sameSemester(name,term.name())).findFirst())
      .orElseThrow(()->error(404,"此学期没有授权课程，请选择其他学期"));
 }
 public Filter resolve(long user,Filter input){
  return resolve(user,input,false);
 }
 Filter resolveLeaveApplications(long user,Filter input){
  return resolve(user,input,true);
 }
 private Filter resolve(long user,Filter input,boolean leaveApplications){
  if(input==null)throw error(400,"请选择查询范围");String semester=text(input.semester());LocalDate from=input.from(),to=input.to();
  if(!semester.isEmpty()){
   var term=resolveSemester(user,input.view(),semester,leaveApplications);
   if(from==null&&to==null){from=term.from();to=term.to();}semester=term.name();
  }
  if(from==null||to==null||to.isBefore(from)||to.isAfter(from.plusDays(365)))throw error(400,"请选择有效日期范围，一次最多366天");
  String status=text(input.status()).isEmpty()?"ALL":input.status(),type=text(input.leaveType()).isEmpty()?"ALL":input.leaveType();
  if(!status.equals("ALL")&&!TeachingService.STATUSES.contains(status)||!type.equals("ALL")&&!LeaveTypes.VALUES.contains(type))throw error(400,"考勤状态或请假分类无效");
  if(!type.equals("ALL")&&!LeaveTypes.ready(db))throw error(503,"请假分类尚未启用，请稍后刷新");
  String search=text(input.search());if(search.length()>100||semester.length()>100)throw error(400,"查询名称过长");
  if(!text(input.courseId()).isEmpty())uuid(input.courseId());if(!text(input.classId()).isEmpty())uuid(input.classId());
  var lessons=input.lessonIds()==null?List.<String>of():List.copyOf(input.lessonIds());if(lessons.size()>250||new HashSet<>(lessons).size()!=lessons.size())throw error(400,"一次最多选择250节不同课程");lessons.forEach(AttendanceRegisterService::uuid);
  return new Filter(input.view(),from,to,semester,text(input.classId()),text(input.courseId()),lessons,status,type,search,input.includeFuture());
 }
 private String semesterName(List<Semester> semesters,String current,String requested,LocalDate today){
  if(requested.equals("CURRENT")||requested.equals("RECENT")&&!current.isEmpty())return current;
  LocalDate cutoff=semesters.stream().filter(term->term.name().equals(current))
      .findFirst().map(Semester::from).orElse(today);
  return semesters.stream().filter(term->requested.equals("PREVIOUS")?term.from().isBefore(cutoff)&&term.to().isBefore(today):!term.from().isAfter(today))
      .max(Comparator.comparing(Semester::to).thenComparing(Semester::from)).map(Semester::name).orElse("");
 }
 private static boolean sameSemester(String a,String b){
  String key=semesterKey(a);
  return a.equals(b)||!key.isEmpty()&&key.equals(semesterKey(b));
 }
 private String leave(){return LeaveTypes.ready(db)?"COALESCE((SELECT leave_request.leave_type FROM teaching_attendance_requests leave_request WHERE leave_request.school_id=l.school_id AND leave_request.lesson_id=l.id AND leave_request.student_id=a.student_id AND leave_request.request_kind IN ('LEAVE','LEAVE_APPEAL') AND leave_request.status='APPROVED' ORDER BY leave_request.reviewed_at DESC,leave_request.id LIMIT 1),'UNSPECIFIED')":"'UNSPECIFIED'";}
 private record Scope(Filter filter,String where,List<Object> args,Instant now,long school){}
 private Scope scope(long user,Filter input){
  return scope(user,input,false);
 }
 private Scope scope(long user,Filter input,boolean currentLeave){
  Filter f=resolve(user,input,currentLeave);var access=teaching.analyticsAccess(user,f.view(),f.from(),f.to(),f.classId(),null,null,366,currentLeave);String where=access.where();var args=new ArrayList<>(access.arguments());
  boolean dateScopedApplications=currentLeave&&TeachingService.isLeaveApproverView(f.view());
  if(!f.semester().isEmpty()&&!dateScopedApplications){where+=" AND c.semester=?";args.add(f.semester());}
  if(!f.courseId().isEmpty()){where+=" AND c.id=?";args.add(f.courseId());}
  if(!f.lessonIds().isEmpty()){
   String selected="l.id IN ("+String.join(",",Collections.nCopies(f.lessonIds().size(),"?"))+")";
   var check=new ArrayList<>(args);check.addAll(f.lessonIds());int allowed=db.queryForObject("SELECT COUNT(DISTINCT l.id)"+BASE+where+" AND "+selected,Integer.class,check.toArray());if(allowed!=f.lessonIds().size())throw error(404,"所选课次有变更，或不在当前授权与日期范围，请重新选择");
   where+=" AND "+selected;args.addAll(f.lessonIds());
  }
  if(!f.includeFuture()){where+=" AND l.starts_at<=?";args.add(Timestamp.from(access.now()));}
  if(!f.status().equals("ALL")){where+=" AND a.status=?";args.add(f.status());}
  if(!f.leaveType().equals("ALL")){where+=" AND a.status='EXCUSED' AND "+leave()+"=?";args.add(f.leaveType());}
  if(!f.search().isEmpty()){String literal="%"+f.search().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";where+=" AND (LOWER(s.name) LIKE ? ESCAPE '!' OR LOWER(s.student_number) LIKE ? ESCAPE '!')";args.add(literal);args.add(literal);}
  // Explicit ID filters fail closed; an empty authorized date window remains a valid empty result.
  if(!f.courseId().isEmpty()&&db.queryForObject("SELECT COUNT(*)"+BASE+access.where()+" AND c.id=?",Integer.class,append(access.arguments(),f.courseId()).toArray())==0)throw error(404,"课程不存在或不在授权范围");
  return new Scope(f,where,List.copyOf(args),access.now(),access.school());
 }
 private static List<Object> append(List<Object> values,Object next){var result=new ArrayList<>(values);result.add(next);return result;}
 private String selectRows(){return "SELECT l.id,l.school_id,l.course_id,c.name AS course,c.semester,c.first_monday,"+analytics.teacherLabel()+" AS teacher,b.id AS class_id,b.name AS class_name,r.college,a.student_id,a.student_number,a.student_name,l.starts_at,l.ends_at,l.finalized,a.status,CASE WHEN a.status='EXCUSED' THEN "+leave()+" ELSE 'NONE' END AS leave_type,"+AttendancePeriods.projection(AttendancePeriods.ready(db))+","+OfflineLeaveState.projection(db)+BASE;}
 private Row mapRow(java.sql.ResultSet r,Instant now)throws java.sql.SQLException{
  Instant start=r.getTimestamp("starts_at").toInstant(),end=r.getTimestamp("ends_at").toInstant();
  String status=r.getString("status");
  boolean started=!start.isAfter(now);
  Integer missed=started&&Set.of("LATE","EARLY_LEAVE").contains(status)?Integer.valueOf(1):started&&"ABSENT".equals(status)?missedPeriods(r,AttendancePeriods.scheduled(r.getLong("school_id"),start,end)):null;
  return new Row(r.getString("id"),r.getString("course_id"),r.getString("course"),r.getString("semester"),r.getString("teacher"),r.getString("class_id"),r.getString("class_name"),r.getString("college"),r.getString("student_id"),r.getString("student_number"),r.getString("student_name"),start,end,status,r.getString("leave_type"),started,r.getBoolean("finalized"),r.getDate("first_monday").toLocalDate(),missed,r.getString("offline_leave_state"));
 }
 static Integer missedPeriods(java.sql.ResultSet row,Integer scheduled)throws java.sql.SQLException {
  Integer recorded=AttendancePeriods.read(row);
  return recorded!=null?recorded:scheduled;
 }
 public AbsenceWarnings absenceWarnings(long user,String semester){
  return courseAbsences(user,semester,null,false).warnings();
 }
 CourseAbsenceSnapshot courseAbsenceSnapshot(long user,String semester,LocalDate asOf){
  return courseAbsences(user,semester,asOf,true);
 }
 private CourseAbsenceSnapshot courseAbsences(long user,String semester,LocalDate asOf,boolean includeEvidence){
  if(text(semester).isEmpty())throw error(400,"请选择要查看的学期");
  var access=scope(user,new Filter("STUDENT",null,null,semester,"","",List.of(),"ALL","ALL","",true));
  // The cutoff affects observed attendance only. The full authorized term remains the denominator.
  Instant endOfCutoff=asOf==null?null:asOf.plusDays(1).atStartOfDay(ZONE).toInstant();
  var occurrences=db.query("SELECT c.id AS course_id,"+analytics.teachingCode()+" AS teaching_code,c.name AS course,l.school_id,l.starts_at,l.ends_at,a.status,"
    +(includeEvidence?"l.id AS lesson_id,b.name AS class_name,":"")
    +AttendancePeriods.projection(AttendancePeriods.ready(db))+BASE+access.where()+" ORDER BY c.id,l.starts_at,l.id LIMIT "+(MAX_ROWS+1),(row,n)->{
   var start=row.getTimestamp("starts_at").toInstant();
   Integer scheduled=AttendancePeriods.scheduled(row.getLong("school_id"),start,row.getTimestamp("ends_at").toInstant());
   boolean started=!start.isAfter(access.now())&&(endOfCutoff==null||start.isBefore(endOfCutoff));
   String status=row.getString("status");
   boolean absent=started&&"ABSENT".equals(status);
   boolean unmarked=started&&"UNKNOWN".equals(status);
   String course=row.getString("course");
   Integer missed=absent?missedPeriods(row,scheduled):null;
   var record=absent&&includeEvidence?new AbsenceRecord(row.getString("lesson_id"),course,row.getString("class_name"),start,missed):null;
   var leave=started&&includeEvidence&&"EXCUSED".equals(status)
       ?new HourRecord(row.getString("lesson_id"),course,row.getString("class_name"),start,scheduled):null;
   return new CourseOccurrence(row.getString("course_id"),row.getString("teaching_code"),course,start,started,scheduled,missed,
       absent,unmarked,record,leave);
  },access.args().toArray());
  if(occurrences.size()>MAX_ROWS)throw error(413,"本学期的课次过多，请联系学校核对");
  Map<String,CourseOrigin> previousCourses=occurrences.isEmpty()?Map.of():previousCourses(access);
  Map<String,List<CourseOccurrence>> grouped=new LinkedHashMap<>();
  int unmarked=0;
  for(var occurrence:occurrences){
   if(occurrence.unmarked())unmarked++;
   var origin=courseOrigin(occurrence.courseId(),occurrence.teachingCode(),previousCourses);
   // An imported teaching code can span independently published weekly arrangements.
   String key=origin.teachingCode()==null?"course:"+origin.courseId():"code:"+origin.teachingCode();
   grouped.computeIfAbsent(key,ignored->new ArrayList<>()).add(occurrence);
  }
  List<CourseAbsence> courses=new ArrayList<>();
  Map<String,List<AbsenceRecord>> records=new HashMap<>();
  Map<String,Integer> unmarkedByCourse=new HashMap<>();
  Map<String,List<HourRecord>> leaveByCourse=new HashMap<>();
  Map<String,UpcomingCourseLesson> upcomingByCourse=new HashMap<>();
  int missed=0,unknown=0;
  for(var group:grouped.values()){
   int courseMissed=0,scheduled=0,unknownAbsences=0;
   boolean scheduleComplete=true;
   for(var occurrence:group){
    if(occurrence.scheduled()==null)scheduleComplete=false;
    else scheduled+=occurrence.scheduled();
    if(occurrence.missed()!=null)courseMissed+=occurrence.missed();
    else if(occurrence.absent())unknownAbsences++;
   }
   if(!includeEvidence&&courseMissed==0&&unknownAbsences==0)continue;
   var course=group.get(0);
   // Keep an authorized, current course ID for the detail link even when the original was replaced.
   courses.add(new CourseAbsence(course.courseId(),course.course(),courseMissed,scheduleComplete?scheduled:null,unknownAbsences,
     scheduleComplete?exceededDenominator(courseMissed,scheduled):null));
   if(includeEvidence){
    var details=group.stream().map(CourseOccurrence::absenceRecord).filter(Objects::nonNull).toList();
    if(!details.isEmpty())records.put(course.courseId(),details);
    int courseUnmarked=(int)group.stream().filter(CourseOccurrence::unmarked).count();
    if(courseUnmarked>0)unmarkedByCourse.put(course.courseId(),courseUnmarked);
    var leave=group.stream().map(CourseOccurrence::recordedLeave).filter(Objects::nonNull).toList();
    if(!leave.isEmpty())leaveByCourse.put(course.courseId(),leave);
    group.stream().filter(item->!item.started()).min(Comparator.comparing(CourseOccurrence::startsAt))
        .ifPresent(item->upcomingByCourse.put(course.courseId(),new UpcomingCourseLesson(item.startsAt(),item.scheduled())));
   }
   missed+=courseMissed;
   unknown+=unknownAbsences;
  }
  courses.sort(Comparator.comparingInt((CourseAbsence course)->course.exceededDenominator()==null?6:course.exceededDenominator())
     .thenComparing(Comparator.comparingInt(CourseAbsence::missedHours).reversed()).thenComparing(CourseAbsence::course));
  List<Integer> reached=new ArrayList<>();
  Integer next=null;
  for(int threshold:SEMESTER_THRESHOLDS){
   if(missed>=threshold)reached.add(threshold);
   else if(next==null)next=threshold;
  }
  var warnings=new AbsenceWarnings(access.filter().semester(),missed,unknown,List.copyOf(reached),next,List.copyOf(courses),unmarked);
  return new CourseAbsenceSnapshot(warnings,Map.copyOf(records),Map.copyOf(unmarkedByCourse),Map.copyOf(leaveByCourse),
      Map.copyOf(upcomingByCourse));
 }
 private Map<String,CourseOrigin> previousCourses(Scope access){
  return previousCourses(access.school(),access.filter().semester());
 }
 private Map<String,CourseOrigin> previousCourses(long school,String semester){
  if(!DatabaseTables.exists(db,"teaching_lesson_changes"))return Map.of();
  boolean singleTerm=!semester.isEmpty();
  var changes=db.query("SELECT h.new_course_id,c.id,"+analytics.teachingCode()
    +" AS teaching_code FROM teaching_lesson_changes h"
    +" JOIN teaching_lessons original ON original.id=h.old_lesson_id AND original.school_id=h.school_id"
    +" JOIN teaching_courses c ON c.id=original.course_id AND c.school_id=h.school_id"
    +" WHERE h.school_id=? AND h.new_course_id IS NOT NULL"+(singleTerm?" AND c.semester=?":"")+" LIMIT "+(MAX_ROWS+1),
    (row,index)->Map.entry(row.getString(1),new CourseOrigin(row.getString(2),row.getString(3))),
    singleTerm?new Object[]{school,semester}:new Object[]{school});
  if(changes.size()>MAX_ROWS)throw error(503,"调课记录超出统计范围，请联系学校核对");
  var result=new HashMap<String,CourseOrigin>();
  for(var change:changes){
   if(result.putIfAbsent(change.getKey(),change.getValue())!=null)throw error(503,"调课来源重复，请联系学校核对");
  }
  return result;
 }
 private static CourseOrigin courseOrigin(String courseId,String teachingCode,Map<String,CourseOrigin> previous){
  var origin=new CourseOrigin(courseId,teachingCode);
  if(!previous.containsKey(courseId))return origin;
  var visited=new HashSet<String>();
  while(previous.containsKey(origin.courseId())){
   if(!visited.add(origin.courseId()))throw error(503,"调课来源循环，请联系学校核对");
   origin=previous.get(origin.courseId());
  }
  return origin;
 }
 private static Integer exceededDenominator(int missed,int scheduled){
  for(int denominator:COURSE_RATIO_DENOMINATORS)if((long)missed*denominator>scheduled)return denominator;
  return null;
 }

 List<String> semestersForOwnCourseRecords(long user,String course,LocalDate from,LocalDate to){
  var access=scope(user,new Filter("STUDENT",from,to,"","","",List.of(),"ALL","ALL","",true));
  return db.queryForList("SELECT DISTINCT c.semester"+BASE+access.where()+" AND c.name=? ORDER BY c.semester LIMIT 2",
      String.class,append(access.args(),course).toArray());
 }

 private record CourseKey(String semester,String teachingCode,String courseId){}
 private record MissedRow(String studentId,String name,String number,CourseKey key,String originId,AbsenceRecord record){}
 private record AbsenceRead(Filter filter,List<MissedRow> rows,Map<String,CourseOrigin> origins,CourseKey selected){}
 private static final class CourseHours {
  final MissedRow first;
  int missed,unknown,scheduled;
  boolean incomplete;
  CourseHours(MissedRow first){this.first=first;}
  void add(Integer hours){if(hours==null)unknown++;else missed+=hours;}
  void plan(Integer hours){if(hours==null)incomplete=true;else scheduled+=hours;}
 }
 private static final class PersonHours {
  final MissedRow first;
  final Map<CourseKey,CourseHours> courses=new LinkedHashMap<>();
  int missed,unknown,lessons;
  PersonHours(MissedRow first){this.first=first;}
  void add(MissedRow row){
   Integer hours=row.record().absenceHours();
   if(hours==null)unknown++;else missed+=hours;
   lessons++;
   courses.computeIfAbsent(row.key(),key->new CourseHours(row)).add(hours);
  }
 }

 public AbsenceReport absences(long user,AbsenceFilter input,AbsenceCriteria criteria,int page){
  return absences(user,input,criteria,page,ALL_ABSENCE_FOCUS);
 }
 AbsenceReport absences(long user,AbsenceFilter input,AbsenceCriteria criteria,int page,AbsenceFocus focus){
  return absences(user,input,criteria,page,focus,false);
 }
 AbsenceReport absences(long user,AbsenceFilter input,AbsenceCriteria criteria,int page,AbsenceFocus focus,boolean ascending){
  return hoursReport(user,input,criteria,page,focus,ascending,"ABSENT","ALL");
 }
 HoursReport approvedLeaveHours(long user,AbsenceFilter input,AbsenceCriteria criteria,int page,AbsenceFocus focus,boolean ascending,String leaveType){
  var report=hoursReport(user,input,criteria,page,focus,ascending,"EXCUSED",leaveType);
  var items=report.items().stream().map(row->new PersonHoursResult(row.studentId(),row.name(),row.studentNumber(),row.className(),row.missedHours(),row.absentLessons(),row.unknownAbsenceRecords(),
      row.courses().stream().map(course->new CourseHoursResult(course.courseId(),course.course(),course.missedHours(),course.scheduledHours(),course.unknownAbsentLessons())).toList())).toList();
  return new HoursReport(report.scope(),report.from(),report.to(),report.semester(),report.criteria(),items,report.page(),report.total(),report.totalPages(),report.unknownAbsenceRecords(),report.unknownSchedules(),report.totalHours());
 }
 private AbsenceReport hoursReport(long user,AbsenceFilter input,AbsenceCriteria criteria,int page,AbsenceFocus focus,boolean ascending,String metric,String leaveType){
  if(criteria==null)criteria=new AbsenceCriteria(null,null,false);
  var data=readHours(user,input,focus,metric,leaveType);
  Map<String,PersonHours> people=new LinkedHashMap<>();
  for(var row:data.rows())people.computeIfAbsent(row.studentId(),id->new PersonHours(row)).add(row);
  if((criteria.courseDenominator()!=null||metric.equals("EXCUSED"))&&!people.isEmpty())addCoursePlans(user,data,focus,people);
  List<PersonAbsence> matches=new ArrayList<>();
  int unknown=0,unknownSchedules=0;
  for(var person:people.values()){
   unknown+=person.unknown;
   List<CourseAbsence> over=new ArrayList<>();
   if(criteria.courseDenominator()!=null||metric.equals("EXCUSED"))for(var course:person.courses.values()){
    if(course.incomplete||course.scheduled==0){unknownSchedules++;if(criteria.courseDenominator()==null)over.add(new CourseAbsence(course.first.originId(),course.first.record().course(),course.missed,null,course.unknown,null));continue;}
    long scaledHours=criteria.courseDenominator()==null?0:(long)course.missed*criteria.courseDenominator();
    long threshold=criteria.courseDenominator()==null?0:(long)course.scheduled*criteria.courseNumerator();
    if(criteria.courseDenominator()==null||scaledHours>threshold||criteria.inclusiveRatio()&&scaledHours==threshold)
     over.add(new CourseAbsence(course.first.originId(),course.first.record().course(),course.missed,course.scheduled,course.unknown,criteria.courseDenominator()));
   }
   boolean hoursMatch=criteria.minimumHours()!=null&&person.missed>=criteria.minimumHours();
   boolean ratioMatch=!over.isEmpty();
   if(!(criteria.either()?hoursMatch||ratioMatch:(criteria.minimumHours()==null||hoursMatch)&&(criteria.courseDenominator()==null||ratioMatch)))continue;
   over.sort(Comparator.comparingInt(CourseAbsence::missedHours).reversed().thenComparing(CourseAbsence::course));
   var first=person.first;
   matches.add(new PersonAbsence(first.studentId(),first.name(),first.number(),first.record().className(),
      person.missed,person.lessons,person.unknown,List.copyOf(over)));
  }
  var order=Comparator.comparingInt(PersonAbsence::missedHours);
  matches.sort((ascending?order:order.reversed()).thenComparing(PersonAbsence::studentNumber).thenComparing(PersonAbsence::studentId));
  var filter=data.filter();
  return new AbsenceReport(label(filter.view()),filter.from(),filter.to(),filter.semester(),criteria,
      absencePage(matches,page),page,matches.size(),absencePages(matches.size()),unknown,unknownSchedules,matches.stream().mapToInt(PersonAbsence::missedHours).sum());
 }
 public AbsenceRecords absenceRecords(long user,AbsenceFilter filter,String studentId,int page){
  uuid(studentId);
  return absenceRecords(user,filter,new AbsenceFocus(null,studentId,null,null),page);
 }
 public AbsenceRecords ownWarningRecords(long user,String semester,String courseId,int page){
  if(text(semester).isEmpty())throw error(400,"请选择要查看的学期");
  uuid(courseId);
  return absenceRecords(user,new AbsenceFilter("STUDENT",null,null,semester,"",courseId,""),ALL_ABSENCE_FOCUS,page);
 }
 AbsenceRecords absenceRecords(long user,AbsenceFilter filter,AbsenceFocus focus,int page){
  var rows=readHours(user,filter,focus,"ABSENT","ALL").rows().stream().map(MissedRow::record).toList();
  return new AbsenceRecords(absencePage(rows,page),page,rows.size(),absencePages(rows.size()));
 }
 HourRecords approvedLeaveRecords(long user,AbsenceFilter filter,AbsenceFocus focus,int page,String leaveType){
  var rows=readHours(user,filter,focus,"EXCUSED",leaveType).rows().stream().map(MissedRow::record)
      .map(row->new HourRecord(row.lessonId(),row.course(),row.className(),row.startsAt(),row.absenceHours())).toList();
  return new HourRecords(absencePage(rows,page),page,rows.size(),absencePages(rows.size()));
 }
 private static int absencePages(int size){return (size+ABSENCE_PAGE_SIZE-1)/ABSENCE_PAGE_SIZE;}
 private static <T> List<T> absencePage(List<T> rows,int page){
  if(page<0||page>0&&page>=absencePages(rows.size()))throw error(400,"记录已变化，请回到第一页");
  return List.copyOf(rows.subList(page*ABSENCE_PAGE_SIZE,Math.min(rows.size(),(page+1)*ABSENCE_PAGE_SIZE)));
 }
 private AbsenceRead readHours(long user,AbsenceFilter input,AbsenceFocus focus,String metric,String leaveType){
  if(input==null)throw error(400,"请选择查询范围");
  var f=resolve(user,new Filter(input.view(),input.from(),input.to(),input.semester(),input.classId(),input.courseId(),List.of(),metric,leaveType,input.search(),false));
  var access=analytics.access(user,new TeachingAnalyticsService.Filter(f.view(),f.from(),f.to(),f.classId(),focus.lessonId(),focus.studentId(),focus.teacherKey(),focus.courseName(),true,leaveType,f.semester(),focus.allowEmptySubject())
      .withMajorClassId(focus.majorClassId()));
  var origins=previousCourses(access.school(),f.semester());
  CourseKey selected=f.courseId().isEmpty()?null:selectedAbsenceCourse(user,f,origins);
  String where=access.where()+" AND l.starts_at<=? AND a.status=?";
  var args=append(access.arguments(),Timestamp.from(access.now()));args.add(metric);
  if(metric.equals("EXCUSED"))where+=" AND EXISTS(SELECT 1 FROM teaching_attendance_requests approved_leave WHERE approved_leave.school_id=l.school_id AND approved_leave.lesson_id=l.id AND approved_leave.student_id=a.student_id AND approved_leave.request_kind IN ('LEAVE','LEAVE_APPEAL') AND approved_leave.status='APPROVED')";
  if(selected!=null){
   where+=" AND c.semester=?";args.add(selected.semester());
   where+=restrictCourse(selected,origins,args);
  }
  if(!f.search().isEmpty()){
   where+=" AND (LOWER(s.name) LIKE ? ESCAPE '!' OR LOWER(s.student_number) LIKE ? ESCAPE '!')";
   args.add(literal(f.search()));args.add(literal(f.search()));
  }
  var rows=db.query("SELECT a.student_id,a.student_name,a.student_number,b.name AS class_name,c.id AS course_id,c.name AS course,c.semester,"
      +analytics.teachingCode()+" AS teaching_code,l.id AS lesson_id,l.school_id,l.starts_at,l.ends_at,"
      +AttendancePeriods.projection(AttendancePeriods.ready(db))+BASE+where+" ORDER BY l.starts_at DESC,l.id,a.student_id LIMIT "+(MAX_ROWS+1),(row,n)->{
   var start=row.getTimestamp("starts_at").toInstant();
   var origin=courseOrigin(row.getString("course_id"),row.getString("teaching_code"),origins);
   var record=new AbsenceRecord(row.getString("lesson_id"),row.getString("course"),row.getString("class_name"),start,
       metric.equals("EXCUSED")?AttendancePeriods.scheduled(row.getLong("school_id"),start,row.getTimestamp("ends_at").toInstant()):missedPeriods(row,AttendancePeriods.scheduled(row.getLong("school_id"),start,row.getTimestamp("ends_at").toInstant())));
   return new MissedRow(row.getString("student_id"),row.getString("student_name"),row.getString("student_number"),
       courseKey(row.getString("semester"),origin),origin.courseId(),record);
  },args.toArray());
  if(rows.size()>MAX_ROWS)throw error(413,"考勤记录过多，请缩小日期或班级范围");
  if(selected!=null)rows=rows.stream().filter(row->selected.equals(row.key())).toList();
  return new AbsenceRead(f,rows,origins,selected);
 }
 private static CourseKey courseKey(String semester,CourseOrigin origin){
  return new CourseKey(semester,origin.teachingCode(),origin.teachingCode()==null?origin.courseId():null);
 }
 private String restrictCourse(CourseKey key,Map<String,CourseOrigin> origins,List<Object> args){
  var linked=origins.keySet().stream().filter(id->key.equals(courseKey(key.semester(),courseOrigin(id,null,origins))))
      .sorted().limit(1001).toList();
  // Keep the canonical Java check authoritative when a course has many replacement sessions.
  if(linked.size()>1000)return "";
  String direct=key.teachingCode()==null?"c.id=?":analytics.teachingCode()+"=?";
  args.add(key.teachingCode()==null?key.courseId():key.teachingCode());
  if(linked.isEmpty())return " AND "+direct;
  args.addAll(linked);
  return " AND ("+direct+" OR c.id IN ("+String.join(",",Collections.nCopies(linked.size(),"?"))+"))";
 }
 private CourseKey selectedAbsenceCourse(long user,Filter f,Map<String,CourseOrigin> origins){
  var catalog=teaching.analyticsCatalogAccess(user,f.view());
  String where=catalog.where()+" AND c.id=?";
  var args=append(catalog.arguments(),f.courseId());
  if(!f.semester().isEmpty()){where+=" AND c.semester=?";args.add(f.semester());}
  var rows=db.query("SELECT c.semester,"+analytics.teachingCode()+" AS teaching_code"+BASE+where+" LIMIT 1",
      (row,n)->courseKey(row.getString("semester"),courseOrigin(f.courseId(),row.getString("teaching_code"),origins)),args.toArray());
  if(rows.isEmpty())throw error(404,"课程不存在或不在授权范围");
  return rows.get(0);
 }
 private void addCoursePlans(long user,AbsenceRead data,AbsenceFocus focus,Map<String,PersonHours> people){
  var access=teaching.analyticsCatalogAccess(user,data.filter().view());
  var common=new ArrayList<>(access.arguments());
  String where=access.where();
  if(data.selected()!=null)where+=restrictCourse(data.selected(),data.origins(),common);
  String select="SELECT a.student_id,c.id AS course_id,"+analytics.teachingCode()+" AS teaching_code,l.school_id,l.starts_at,l.ends_at"+BASE+where+" AND c.semester=?";
  Map<String,Set<String>> terms=new LinkedHashMap<>();
  people.forEach((id,person)->person.courses.keySet().forEach(key->terms.computeIfAbsent(key.semester(),term->new LinkedHashSet<>()).add(id)));
  int remaining=MAX_ROWS;
  for(var term:terms.entrySet()){
   var ids=new ArrayList<>(term.getValue());
   for(int start=0;start<ids.size();start+=250){
    var batch=ids.subList(start,Math.min(start+250,ids.size()));
    var args=append(common,term.getKey());args.addAll(batch);
    int[] scanned={0};
    db.query(select+" AND a.student_id IN ("+String.join(",",Collections.nCopies(batch.size(),"?"))+") LIMIT "+(remaining+1),row->{
     scanned[0]++;
     var origin=courseOrigin(row.getString("course_id"),row.getString("teaching_code"),data.origins());
     var course=people.get(row.getString("student_id")).courses.get(courseKey(term.getKey(),origin));
     if(course!=null)course.plan(AttendancePeriods.scheduled(row.getLong("school_id"),row.getTimestamp("starts_at").toInstant(),row.getTimestamp("ends_at").toInstant()));
    },args.toArray());
    remaining-=scanned[0];
    if(remaining<0)throw error(413,"课程计划较多，请先选择班级或缩小查询范围");
   }
  }
 }
 public Snapshot snapshot(long user,Filter input){
  var scope=scope(user,input);var rows=db.query(selectRows()+scope.where()+" ORDER BY l.starts_at,c.id,a.student_number,a.student_id LIMIT "+(MAX_ROWS+1),(r,n)->mapRow(r,scope.now()),scope.args().toArray());
  if(rows.size()>MAX_ROWS)throw error(413,"记录超过10万人次，请按课程或班级分批查询和导出");
  var summary=new LinkedHashMap<String,Long>();for(String key:List.of("expected","marked","absent","unmarked","on_time","late","early_leave","excused","future"))summary.put(key,0L);
  Set<String> students=new HashSet<>(),lessons=new HashSet<>();for(var row:rows){students.add(row.studentId());lessons.add(row.lessonId());if(!row.started()){summary.compute("future",(k,v)->v+1);continue;}summary.compute("expected",(k,v)->v+1);summary.compute(row.status().equals("UNKNOWN")?"unmarked":"marked",(k,v)->v+1);String key=switch(row.status()){case "ON_TIME"->"on_time";case "ABSENT"->"absent";case "LATE"->"late";case "EARLY_LEAVE"->"early_leave";case "EXCUSED"->"excused";case "UNKNOWN"->null;default->throw error(503,"存在异常考勤状态，请先核对");};if(key!=null)summary.compute(key,(k,v)->v+1);}
  summary.put("students",(long)students.size());summary.put("lessons",(long)lessons.size());return new Snapshot(scope.filter(),List.copyOf(rows),summary,label(scope.filter().view()),scope.now());
 }
 public Map<String,Object> page(long user,Filter input,int page){
  if(page<0||page>100000)throw error(400,"页码无效");var access=scope(user,input);var values=new ArrayList<Object>();values.add(Timestamp.from(access.now()));values.addAll(access.args());
  String grouped=" FROM (SELECT a.status,a.student_id,l.id,CASE WHEN l.starts_at<=? THEN 1 ELSE 0 END AS started"+BASE+access.where()+") records";
  var sums=db.queryForMap("SELECT COUNT(*) AS total,COUNT(DISTINCT student_id) AS students,COUNT(DISTINCT id) AS lessons,SUM(started) AS expected,SUM(CASE WHEN started=0 THEN 1 ELSE 0 END) AS future,SUM(CASE WHEN started=1 AND status<>'UNKNOWN' THEN 1 ELSE 0 END) AS marked,SUM(CASE WHEN started=1 AND status='UNKNOWN' THEN 1 ELSE 0 END) AS unmarked,SUM(CASE WHEN started=1 AND status='ABSENT' THEN 1 ELSE 0 END) AS absent,SUM(CASE WHEN started=1 AND status='ON_TIME' THEN 1 ELSE 0 END) AS on_time,SUM(CASE WHEN started=1 AND status='LATE' THEN 1 ELSE 0 END) AS late,SUM(CASE WHEN started=1 AND status='EARLY_LEAVE' THEN 1 ELSE 0 END) AS early_leave,SUM(CASE WHEN started=1 AND status='EXCUSED' THEN 1 ELSE 0 END) AS excused"+grouped,values.toArray());
  Map<String,Long> summary=new LinkedHashMap<>();sums.forEach((key,value)->summary.put(key.toLowerCase(Locale.ROOT),value==null?0L:((Number)value).longValue()));long total=summary.remove("total"),pages=(total+49)/50;if(page>0&&page>=pages)throw error(400,"记录已变化，请回到第一页");
  var args=new ArrayList<>(access.args());args.add(page*50);var rows=db.query(selectRows()+access.where()+" ORDER BY l.starts_at DESC,c.id,a.student_number,a.student_id LIMIT 50 OFFSET ?",(r,n)->mapRow(r,access.now()),args.toArray());
  return Map.of("filter",access.filter(),"items",rows,"summary",summary,"page",page,"total",total,"totalPages",pages,"scope",label(access.filter().view()));
 }
 public List<Map<String,Object>> lessons(long user,Filter input){
  var access=scope(user,input);var rows=db.query("SELECT l.id,c.name,MIN(b.name) AS class_name,"+analytics.teacherLabel()+" AS teacher,l.starts_at,l.finalized"+BASE+access.where()+" GROUP BY l.id,c.id,c.name,c.school_id,c.teacher_id,l.starts_at,l.finalized ORDER BY l.starts_at,l.id LIMIT 1001",(r,n)->Map.<String,Object>of("id",r.getString("id"),"course",r.getString("name"),"className",r.getString("class_name"),"teacher",r.getString("teacher"),"startsAt",r.getTimestamp("starts_at").toInstant(),"finalized",r.getBoolean("finalized")),access.args().toArray());
  if(rows.size()>1000)throw error(413,"课次超过1000节，请先选课程或班级");return rows;
 }
 /** Formal schedules and directories share exactly the captured-roster authorization boundary. */
 public Map<String,Object> materials(long user,Filter input,String type,String grouping,String course,String teacher){
  if(!Set.of("DIRECTORY","CALENDAR").contains(type))throw error(400,"资料类型无效");
  var scoped=scope(user,new Filter(input.view(),input.from(),input.to(),input.semester(),input.classId(),input.courseId(),input.lessonIds(),"ALL","ALL",input.search(),true));
  String where=scoped.where();var args=new ArrayList<>(scoped.args());
  if(!text(course).isEmpty()){where+=" AND LOWER(c.name) LIKE ? ESCAPE '!'";args.add(literal(course));}
  if(!text(teacher).isEmpty()){where+=" AND LOWER("+analytics.teacherLabel()+") LIKE ? ESCAPE '!'";args.add(literal(teacher));}
  if(type.equals("CALENDAR")&&!scoped.filter().search().isEmpty()){
   String exact=" AND (LOWER(s.name)=? OR LOWER(s.student_number)=?)";var exactArgs=new ArrayList<>(args);exactArgs.add(scoped.filter().search().toLowerCase(Locale.ROOT));exactArgs.add(scoped.filter().search().toLowerCase(Locale.ROOT));
   int count=db.queryForObject("SELECT COUNT(DISTINCT s.id)"+BASE+where+exact,Integer.class,exactArgs.toArray());
   if(count>0){where+=exact;args=exactArgs;}
   else count=db.queryForObject("SELECT COUNT(DISTINCT s.id)"+BASE+where,Integer.class,args.toArray());
   if(count>1)throw error(400,"找到多位同名学生，请补充学号或完整班级再查课表");
  }
  String teacherKey=analytics.teacherKey(),teacherLabel=analytics.teacherLabel();
  var totals=db.queryForMap("SELECT COUNT(DISTINCT s.id) AS students,COUNT(DISTINCT b.id) AS classes,COUNT(DISTINCT c.id) AS courses,COUNT(DISTINCT l.id) AS lessons,COUNT(DISTINCT CASE WHEN "+teacherKey+" NOT LIKE 'unassigned:%' THEN "+teacherKey+" ELSE NULL END) AS teacher_archives,COUNT(DISTINCT CASE WHEN "+teacherKey+" LIKE 'unassigned:%' THEN c.id ELSE NULL END) AS unassigned_courses,COUNT(DISTINCT CASE WHEN EXISTS(SELECT 1 FROM users linked WHERE linked.id=c.teacher_id AND linked.school_id=c.school_id AND linked.status=1) THEN c.teacher_id ELSE NULL END) AS linked_accounts"+BASE+where,args.toArray());
  var summary=new LinkedHashMap<String,Object>();totals.forEach((key,value)->summary.put(key.toLowerCase(Locale.ROOT),((Number)value).longValue()));
  String key,select,group,order;String rowKind;
  if(type.equals("CALENDAR")){
   key="l.id";select="c.name AS course,"+teacherLabel+" AS teacher,c.room,l.starts_at,l.ends_at,CASE WHEN COUNT(DISTINCT b.id)=1 THEN MIN(b.name) ELSE CONCAT(COUNT(DISTINCT b.id),' 个授权班级') END AS class_name";
   group="l.id,c.id,c.name,c.school_id,c.teacher_id,c.room,l.starts_at,l.ends_at";order="l.starts_at,l.id";rowKind="LESSONS";
  }else{
   rowKind=switch(grouping){case "STUDENTS","TEACHERS","LESSONS"->grouping;default->"CLASSES";};
   switch(rowKind){
    case "STUDENTS"->{key="s.id";select="s.name AS student,s.student_number,COUNT(DISTINCT b.id) AS classes,COUNT(DISTINCT c.id) AS courses";group="s.id,s.name,s.student_number";order="s.student_number,s.id";}
    case "TEACHERS"->{key=teacherKey;select="MIN("+teacherLabel+") AS teacher,COUNT(DISTINCT c.id) AS courses,COUNT(DISTINCT b.id) AS classes,COUNT(DISTINCT s.id) AS students";group=teacherKey;order="teacher";}
    case "LESSONS"->{key="c.id";select="c.name AS course,"+teacherLabel+" AS teacher,COUNT(DISTINCT b.id) AS classes,COUNT(DISTINCT s.id) AS students,COUNT(DISTINCT l.id) AS lessons";group="c.id,c.name,c.school_id,c.teacher_id";order="c.name,c.id";}
    default->{key="b.id";select="b.name AS class_name,MIN(r.college) AS college,COUNT(DISTINCT s.id) AS students,COUNT(DISTINCT c.id) AS courses";group="b.id,b.name";order="b.name,b.id";}
   }
  }
  if(type.equals("DIRECTORY")&&rowKind.equals("TEACHERS"))where+=" AND "+teacherKey+" NOT LIKE 'unassigned:%'";
  long total=db.queryForObject("SELECT COUNT(DISTINCT "+key+")"+BASE+where,Long.class,args.toArray());
  var rows=db.queryForList("SELECT "+select+BASE+where+" GROUP BY "+group+" ORDER BY "+order+" LIMIT 20",args.toArray());
  var clean=new ArrayList<Map<String,Object>>();for(var row:rows){var normalized=new LinkedHashMap<String,Object>();row.forEach((k,v)->normalized.put(k.toLowerCase(Locale.ROOT),v instanceof Timestamp time?time.toInstant().toString():v));clean.add(normalized);}
  var result=new LinkedHashMap<String,Object>();result.put("type",type);result.put("rowKind",rowKind);result.put("summary",summary);result.put("rows",clean);result.put("rowTotal",total);result.put("truncated",total>20);result.put("from",scoped.filter().from().toString());result.put("to",scoped.filter().to().toString());result.put("scope",label(input.view()).replace("考勤","资料"));result.put("coverage","已接入并发布的课程名单；不代表全院所有学籍或人事档案");return result;
 }
 private static String literal(String value){return "%"+value.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
 public Map<String,Object> leaveRequests(long user,Filter input,String state){return leaveRequests(user,input,state,"","");}
 public Map<String,Object> leaveRequests(long user,Filter input,String state,String course,String teacher){
  return leaveRequests(user,input,state,course,teacher,"LEAVE");
 }
 public Map<String,Object> leaveRequests(long user,Filter input,String state,String course,String teacher,String kind){
  return leaveRequests(user,input,state,course,teacher,kind,false);
 }
 Map<String,Object> leaveRequests(long user,Filter input,String state,String course,String teacher,String kind,boolean reviewOnly){
  if(!Set.of("ALL","PENDING","APPROVED","REJECTED").contains(state))throw error(400,"审批状态无效");
  if(!Set.of("LEAVE","LEAVE_CANCEL").contains(kind))throw error(400,"申请类型无效");
  if(reviewOnly&&(!TeachingService.isLeaveApproverView(input.view())||!"PENDING".equals(state)))
   throw error(403,"待办查询须使用本人审批权限");
  var unfiltered=new Filter(input.view(),input.from(),input.to(),input.semester(),input.classId(),input.courseId(),input.lessonIds(),"ALL","ALL",input.search(),true);
  var scope=scope(user,unfiltered,true);String where=scope.where();var args=new ArrayList<>(scope.args());
  if(!text(course).isEmpty()){where+=" AND c.name LIKE ? ESCAPE '!'";args.add("%"+course.replace("!","!!").replace("%","!%").replace("_","!_")+"%");}
  if(!text(teacher).isEmpty()){where+=" AND "+analytics.teacherLabel()+" LIKE ? ESCAPE '!'";args.add("%"+teacher.replace("!","!!").replace("%","!%").replace("_","!_")+"%");}
  int scheduledLessons=db.queryForObject("SELECT COUNT(DISTINCT l.id)"+BASE+where,Integer.class,args.toArray());
  if ("LEAVE".equals(kind)) where+=" AND req.request_kind IN ('LEAVE','LEAVE_APPEAL')";
  else {where+=" AND req.request_kind=?";args.add(kind);}
  if(state.equals("ALL"))where+=" AND req.status IN ('PENDING','APPROVED','REJECTED')";
  else {where+=" AND req.status=?";args.add(state);}
  String type=text(input.leaveType()).isEmpty()?"ALL":input.leaveType();
  if(!type.equals("ALL")){
   if(!LeaveTypes.VALUES.contains(type))throw error(400,"请假分类无效");
   if(!LeaveTypes.ready(db))throw error(503,"请假分类尚未启用");
   where+=" AND req.leave_type=?";args.add(type);
  }
  boolean reviewView=TeachingService.isLeaveApproverView(input.view());
  boolean dayApplications=com.campusai.database.DatabaseTables.exists(db,"teaching_day_leave_applications")
    &&com.campusai.database.DatabaseTables.exists(db,"teaching_day_leave_lessons");
  String joins=BASE+" JOIN teaching_attendance_requests req ON req.lesson_id=a.lesson_id AND req.student_id=a.student_id AND req.school_id=l.school_id";
  if(dayApplications)joins+=" LEFT JOIN teaching_day_leave_lessons request_link ON request_link.request_id=req.id"
    +" LEFT JOIN teaching_day_leave_applications request_group ON request_group.id=request_link.application_id"
    +" AND request_group.school_id=req.school_id AND request_group.student_id=req.student_id";
  if(reviewOnly){
   where+=" AND req.requester_id<>? AND (l.ends_at>? OR req.request_kind='LEAVE_APPEAL')";
   args.add(user);args.add(Timestamp.from(scope.now()));
   if(dayApplications){
    where+=" AND ((request_group.approval_role=? AND request_group.status='PENDING' AND request_group.to_date>=?)"
      +("COUNSELOR".equals(input.view())?" OR request_link.application_id IS NULL":"")+")";
    args.add(input.view());args.add(java.sql.Date.valueOf(today()));
   }else if(!"COUNSELOR".equals(input.view()))where+=" AND 1=0";
  }
  var orphanArgs=new ArrayList<Object>();
  String orphan=dayApplications?orphanDayLeaves(user,scope,state,course,teacher,kind,type,reviewOnly,orphanArgs):"";
  var countArgs=new ArrayList<>(args);countArgs.addAll(orphanArgs);
  String identity=dayApplications?"COALESCE(request_group.id,req.id)":"req.id";
  String facts="SELECT a.student_id,req.status,"+identity+" AS application_key"+joins+where
    +(orphan.isEmpty()?"":" UNION ALL SELECT d.student_id,d.status,d.id"+orphan);
  var counts=db.queryForObject("""
    SELECT COUNT(*),COUNT(DISTINCT student_id),
           COUNT(DISTINCT CASE WHEN status='APPROVED' THEN student_id END),
           COUNT(DISTINCT CASE WHEN status='PENDING' THEN student_id END),
           COUNT(DISTINCT CASE WHEN status='REJECTED' THEN student_id END),
           COUNT(DISTINCT application_key)
    FROM (
    """+facts+") leave_facts",(rs,index)->List.of(rs.getInt(1),rs.getInt(2),rs.getInt(3),rs.getInt(4),rs.getInt(5),rs.getInt(6)),countArgs.toArray());
  int total=counts.get(0);
  boolean privateDetails=Set.of("STUDENT","COUNSELOR","SECRETARY").contains(input.view());
  String notes=privateDetails?"req.reason,req.response,":"";
  String ids=reviewView?"req.id AS request_id,l.id AS lesson_id,l.revision AS lesson_revision,":"";
  String groupColumns=reviewView&&dayApplications
    ?"request_group.id AS application_id,request_group.approval_role,request_group.days AS leave_days,"
       +"request_group.from_date AS leave_from,request_group.to_date AS leave_to,":"";
  String className=reviewView
    ?"(SELECT current_class.name FROM teaching_classes current_class WHERE current_class.id=s.class_id AND current_class.school_id=s.school_id)":"b.name";
  var rows=db.queryForList("SELECT a.student_name AS student,c.name AS course,"+className+" AS class_name,l.starts_at,l.ends_at,"
    +ids+groupColumns+"l.cancelled,req.requester_id,req.status,req.request_kind,"+notes+(LeaveTypes.ready(db)?"req.leave_type":"'UNSPECIFIED'")
    +" AS leave_type"+joins+where+" ORDER BY req.created_at DESC,req.id LIMIT 20",args.toArray());
  var result=new ArrayList<Map<String,Object>>();
  for(var row:rows){
   var value=new LinkedHashMap<String,Object>();
   row.forEach((k,v)->value.put(k.toLowerCase(Locale.ROOT),v instanceof Timestamp t?t.toInstant().toString():v));
   boolean cancelled=Boolean.TRUE.equals(value.get("cancelled"))||value.get("cancelled") instanceof Number flag&&flag.intValue()!=0;
   long requester=((Number)value.remove("requester_id")).longValue();
   value.put("cancelled",cancelled);
   String approvalRole="COUNSELOR";
   if(value.get("application_id")!=null){
    approvalRole=(String)value.get("approval_role");
    value.put("leave_from",value.get("leave_from").toString());
    value.put("leave_to",value.get("leave_to").toString());
   }else for(String field:List.of("application_id","approval_role","leave_days","leave_from","leave_to"))value.remove(field);
   if(!input.view().equals(approvalRole)&&!"STUDENT".equals(input.view())){value.remove("reason");value.remove("response");}
   value.put("can_review",approvalRole.equals(input.view())&&"PENDING".equals(value.get("status"))&&!cancelled&&requester!=user&&("LEAVE_APPEAL".equals(value.get("request_kind"))||clock.instant().isBefore(java.time.Instant.parse((String)value.get("ends_at")))));
   if ("LEAVE_APPEAL".equals(value.get("request_kind"))) {
    value.put("request_kind","LEAVE");
    value.put("leave_appeal",true);
   }
   result.add(value);
  }
  if(!orphan.isEmpty()){
   var applications=db.queryForList("SELECT d.*,s.name AS student,b.name AS class_name"+orphan+" ORDER BY d.created_at DESC,d.id LIMIT 20",orphanArgs.toArray());
   for(var d:applications){
    boolean own=((Number)d.get("requester_id")).longValue()==user;
    boolean canReview=input.view().equals(d.get("approval_role"))&&!own&&"PENDING".equals(d.get("status"))
      &&!((java.sql.Date)d.get("to_date")).toLocalDate().isBefore(today());
    var value=new LinkedHashMap<String,Object>();value.put("application_id",d.get("id"));value.put("student",d.get("student"));value.put("class_name",d.get("class_name"));
    value.put("course","按天请假 · 暂无已发布课程");value.put("status",d.get("status"));value.put("request_kind",d.get("request_kind"));value.put("leave_type",d.get("leave_type"));value.put("approval_role",d.get("approval_role"));
    value.put("leave_days",d.get("days"));value.put("leave_from",d.get("from_date").toString());value.put("leave_to",d.get("to_date").toString());value.put("can_review",canReview);value.put("cancelled",false);
    value.put("starts_at",((java.sql.Date)d.get("from_date")).toLocalDate().atStartOfDay(ZONE).toInstant().toString());value.put("ends_at",((java.sql.Date)d.get("to_date")).toLocalDate().plusDays(1).atStartOfDay(ZONE).toInstant().toString());
    if(own||input.view().equals(d.get("approval_role"))){value.put("reason",d.get("reason"));value.put("response",d.get("response"));}
    result.add(0,value);
   }
  }
  if(result.size()>20)result=new ArrayList<>(result.subList(0,20));
  var answer=new LinkedHashMap<String,Object>(Map.ofEntries(
    Map.entry("rows",result),Map.entry("rowTotal",total),Map.entry("studentsTotal",counts.get(1)),
    Map.entry("applicationsTotal",counts.get(5)),Map.entry("truncated",total>20),
    Map.entry("scope",label(input.view())),Map.entry("from",scope.filter().from().toString()),Map.entry("to",scope.filter().to().toString()),
    Map.entry("type","LEAVE_REQUESTS"),Map.entry("requestKind",kind),Map.entry("scheduledLessons",scheduledLessons),
    Map.entry("leaveCounts",Map.of("approved",counts.get(2),"pending",counts.get(3),"rejected",counts.get(4)))));
  if(total>0&&(reviewOnly||scheduledLessons==0)){
   String requestLabel="LEAVE_CANCEL".equals(kind)?"销假":"ALL".equals(type)?"请假":LeaveTypes.label(type);
   answer.put("headline",counts.get(5)+" 份"+(reviewOnly?"待审批":"")+requestLabel+"申请");
  }
  return answer;
 }
 /** Date applications without published lessons remain visible in authorized AI queries. */
 private String orphanDayLeaves(long user,Scope scope,String state,String course,String teacher,String kind,String type,boolean reviewOnly,List<Object> args){
  var f=scope.filter();
  if("TEACHER".equals(f.view())||!text(course).isEmpty()||!text(teacher).isEmpty()||!f.courseId().isEmpty()||!f.lessonIds().isEmpty())return "";
  String where=DayLeaveService.applicationJoins(f.view())
    +" WHERE d.school_id=? AND d.from_date<=? AND d.to_date>=? AND d.request_kind=?"
    +" AND NOT EXISTS(SELECT 1 FROM teaching_day_leave_lessons x JOIN teaching_attendance_scopes enrolled"
    +" ON enrolled.lesson_id=x.lesson_id AND enrolled.student_id=d.student_id AND enrolled.school_id=d.school_id"
    +" WHERE x.application_id=d.id AND enrolled.withdrawn=FALSE)";
  args.add(scope.school());args.add(java.sql.Date.valueOf(f.to()));args.add(java.sql.Date.valueOf(f.from()));args.add(kind);
  switch(f.view()){
   case "STUDENT" -> {where+=" AND d.requester_id=? AND s.user_id=?";args.add(user);args.add(user);}
   case "COUNSELOR","SECRETARY" -> {where+=" AND "+TeachingService.leaveClassGrant(f.view(),"b");args.add(user);}
   case "ADMIN" -> { }
   default -> throw error(403,"没有请假查看权限");
  }
  if(!f.classId().isEmpty()){where+=" AND b.id=?";args.add(f.classId());}
  if(!f.search().isEmpty()){where+=" AND (LOWER(s.name) LIKE ? ESCAPE '!' OR LOWER(s.student_number) LIKE ? ESCAPE '!')";String pattern="%"+f.search().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";args.add(pattern);args.add(pattern);}
  if(state.equals("ALL"))where+=" AND d.status IN ('PENDING','APPROVED','REJECTED')";else{where+=" AND d.status=?";args.add(state);}
  if(reviewOnly){
   where+=" AND d.approval_role=? AND d.requester_id<>? AND d.to_date>=?";
   args.add(f.view());args.add(user);args.add(java.sql.Date.valueOf(today()));
  }
  if(!type.equals("ALL")){where+=" AND d.leave_type=?";args.add(type);}
  return where;
 }
 public static String label(String view){return switch(view){case "STUDENT"->"本人考勤";case "TEACHER"->"本人任课班级";case "COUNSELOR"->"本人负责班级";case "SECRETARY"->"本人授权学院及班级";case "ADMIN"->"本校管理员范围";default->throw error(403,"没有考勤查看权限");};}
}
