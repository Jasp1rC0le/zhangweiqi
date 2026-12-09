package com.campusai.teaching;

import com.campusai.security.AccountPasswordPolicy;
import com.campusai.security.PrivacyPolicyVersion;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Off by default. Administrative identity review is required before a token can confer any access. */
@Service
public class TeachingActivationService {
 private final JdbcTemplate db;private final ObjectMapper json;private final PasswordEncoder passwords;private final TeachingIdentityService identities;private final TeachingIntakeService intake;private final boolean enabled;private final Clock clock;private final SecureRandom random=new SecureRandom();
 @Autowired public TeachingActivationService(JdbcTemplate db,ObjectMapper json,PasswordEncoder passwords,TeachingIdentityService identities,TeachingIntakeService intake,@Value("${app.teaching.activation-enabled:false}")boolean enabled){this(db,json,passwords,identities,intake,enabled,Clock.systemUTC());}
 public TeachingActivationService(JdbcTemplate db,ObjectMapper json,PasswordEncoder passwords,TeachingIdentityService identities,TeachingIntakeService intake,boolean enabled,Clock clock){this.db=db;this.json=json;this.passwords=passwords;this.identities=identities;this.intake=intake;this.enabled=enabled;this.clock=clock;}
 @Autowired(required=false) private TeachingResponsibilityService responsibilities;
 public record Selection(String username,String teacherProfileId,List<String> teachingCodes,String teachingRole,List<String> classIds){
  public Selection(String username,String teacherProfileId,List<String> teachingCodes){this(username,teacherProfileId,teachingCodes,"TEACHER",List.of());}
  public Selection{teachingRole=teachingRole==null?"TEACHER":teachingRole;classIds=classIds==null?List.of():List.copyOf(classIds);}
 }
 public record Provision(Selection selection,String scopeHash,String requestId){}
 public record SecretaryPlan(String username,String name,List<String> classIds){}
 public record SecretaryProvision(SecretaryPlan plan,String scopeHash,String requestId){}
 public record Issue(String scopeHash,int revision,boolean identityVerified,String evidenceRef){}
 public record Revoke(int revision,String evidenceRef){}
 public record Activation(String code,String password,Boolean privacyAccepted,String policyVersion){}
 private record Source(long school,String username,String profile,String label,String clazz,List<String> codes,List<Map<String,Object>> rows,String hash,int students,int lessons,String role,List<String> classes){}
 private static ResponseStatusException error(int code,String text){return new ResponseStatusException(HttpStatus.valueOf(code),text);}
 private void ready(){if(!enabled||!identities.enabled())throw error(503,"教学账号激活尚未开放");}
 private long checkedAdmin(long actor){if(!identities.enabled())throw error(503,"教学身份尚未启用");if(!Boolean.TRUE.equals(intake.status(actor).get("enabled")))throw error(503,"任课审核尚未开放");var found=db.queryForList("SELECT school_id FROM users WHERE id=? AND status=1 AND role='ADMIN' AND school_id>0",Long.class,actor);if(found.size()!=1)throw error(403,"需要本校管理员");return found.get(0);}
 private long admin(long actor){ready();return checkedAdmin(actor);}
 private static void uuid(String value){try{if(value==null||!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException();}catch(IllegalArgumentException e){throw error(400,"资料编号无效");}}
 private static String text(String value,int max){if(value==null||value.isBlank()||value.length()>max||value.chars().anyMatch(Character::isISOControl))throw error(400,"核验资料无效");return value.trim();}
 private static String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
 private String secret(){byte[] bytes=new byte[32];random.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
 private List<Map<String,Object>> rows(String sql,Object...args){return db.queryForList(sql,args).stream().map(row->{Map<String,Object> lower=new LinkedHashMap<>();row.forEach((k,v)->lower.put(k.toLowerCase(Locale.ROOT),v));return lower;}).toList();}
 private void lockSchool(long school){db.queryForList("SELECT id FROM users WHERE school_id=? AND role='ADMIN' ORDER BY id FOR UPDATE",school);}
 private Source source(long school, Selection input) {
  if (input != null && Set.of("COUNSELOR", "SECRETARY").contains(input.teachingRole))
   return classStaffSource(school, input);
  if (input != null && !"TEACHER".equals(input.teachingRole))
   throw error(400, "只能预建已明确核验的教学账号");
  if (input == null || input.username == null || !input.username.matches("[a-z]{3,50}")
      || input.teachingCodes == null || input.teachingCodes.isEmpty() || input.teachingCodes.size() > 10)
   throw error(400, "请核对小写拼音用户名及课程");
  uuid(input.teacherProfileId);
  var codes = input.teachingCodes.stream().map(code -> text(code, 80)).distinct().sorted().toList();
  if (codes.size() != input.teachingCodes.size()) throw error(400, "教学班重复");
  var requestedClasses = input.classIds.stream().distinct().sorted().toList();
  if (requestedClasses.size() != input.classIds.size() || requestedClasses.size() > 4)
   throw error(400, "请核对任课班级范围");
  requestedClasses.forEach(TeachingActivationService::uuid);
  var profile = rows("SELECT label FROM teaching_staff_candidates WHERE id=? AND school_id=? AND kind='TEACHER'",
      input.teacherProfileId, school);
  if (profile.size() != 1) throw error(404, "任课来源不存在或不在本校");
  String label = (String)profile.get(0).get("label");
  String codeSlots = String.join(",", Collections.nCopies(codes.size(), "?"));
  var arguments = new ArrayList<Object>(List.of(school, input.teacherProfileId));
  arguments.addAll(codes);
  var verified = rows("""
      SELECT i.id AS candidate_id, i.class_id AS source_class, i.course, i.teaching_code,
             i.teacher_label, i.weekday, i.first_period, i.last_period, i.weeks, i.room,
             c.id AS course_id, x.source_sha256, x.fields_sha256, c.weeks_json,
             c.class_id AS formal_class, c.name AS formal_name, c.semester AS formal_semester,
             c.first_monday AS formal_monday, c.weekday AS formal_weekday,
             c.start_time AS formal_start, c.end_time AS formal_end, c.room AS formal_room
        FROM teaching_source_course_links z
        JOIN teaching_intake_candidates i ON i.id=z.candidate_id AND i.school_id=z.school_id AND i.class_id=z.class_id
        JOIN teaching_intake_source_checks x ON x.candidate_id=i.id AND x.school_id=i.school_id
               AND x.fields_sha256=z.fields_sha256 AND x.source_sha256=z.source_sha256
        JOIN teaching_source_publications p ON p.course_id=i.published_course_id AND p.school_id=i.school_id
        JOIN teaching_courses c ON c.id=p.course_id AND c.school_id=p.school_id AND c.class_id=p.class_id
       WHERE z.school_id=? AND z.teacher_candidate_id=? AND i.teaching_code IN (%s)
         AND c.teacher_id IS NULL AND i.status='PENDING' AND i.course NOT LIKE '%%体育%%'
       ORDER BY i.id
      """.formatted(codeSlots), arguments.toArray());
  var selected = verified.stream()
      .filter(row -> requestedClasses.isEmpty() || requestedClasses.contains(row.get("source_class")))
      .filter(row -> intake.permitsClass(school, (String)row.get("source_class")))
      .toList();
  var classes = selected.stream().map(row -> (String)row.get("source_class")).distinct().sorted().toList();
  if (selected.isEmpty() || selected.size() > 50 || classes.size() > 4
      || !requestedClasses.isEmpty() && !classes.equals(requestedClasses)
      || selected.stream().map(row -> row.get("teaching_code")).distinct().count() != codes.size())
   throw error(409, "任课资料尚未完整发布或已绑定，请重新核对");
  var expected = new ArrayList<Object>(List.of(school, label));
  expected.addAll(classes);
  expected.addAll(codes);
  String classSlots = String.join(",", Collections.nCopies(classes.size(), "?"));
  // A source correction can leave a review-only row outside the formal timetable.
  int expectedRows = db.queryForObject("SELECT COUNT(*) FROM teaching_intake_candidates i "
      + "WHERE i.school_id=? AND i.teacher_label=? AND i.class_id IN (" + classSlots + ") "
      + "AND i.teaching_code IN (" + codeSlots + ") AND i.course NOT LIKE '%体育%' "
      + "AND NOT (i.status='SOURCE_REVIEW' AND i.published_course_id IS NULL AND NOT EXISTS("
      + "SELECT 1 FROM teaching_intake_source_checks x WHERE x.candidate_id=i.id AND x.school_id=i.school_id))",
      Integer.class, expected.toArray());
  if (expectedRows != selected.size()) throw error(409, "任课安排未全部核验，请刷新范围");

  var offerings = new LinkedHashMap<String, List<Map<String,Object>>>();
  for (var row : selected) {
   int classNumber = TeachingIntakeService.sourceClassNumber(school, (String)row.get("source_class"));
   String fields = json.writeValueAsString(List.of(classNumber, row.get("course"), row.get("teaching_code"),
       row.get("teacher_label"), row.get("weekday"), row.get("first_period"), row.get("last_period"),
       row.get("weeks"), row.get("room")));
   if (!label.equals(row.get("teacher_label")) || !sha(fields).equals(row.get("fields_sha256")))
    throw error(409, "原课表字段已变化，未按姓名猜配");
   String[] bells = ZhongdeBellSchedule.times(((Number)row.get("first_period")).intValue(),
       ((Number)row.get("last_period")).intValue(), false, false);
   if (!row.get("course").equals(row.get("formal_name"))
       || !ZhongdeBellSchedule.TERM.equals(row.get("formal_semester"))
       || !ZhongdeBellSchedule.FIRST_MONDAY.equals(((java.sql.Date)row.get("formal_monday")).toLocalDate())
       || !row.get("weekday").equals(row.get("formal_weekday"))
       || !bells[0].equals(row.get("formal_start")) || !bells[1].equals(row.get("formal_end"))
       || !row.get("room").equals(row.get("formal_room"))
       || !TeachingIntakeService.weeks((String)row.get("weeks")).equals(json.readValue(
           (String)row.get("weeks_json"), new tools.jackson.core.type.TypeReference<List<Integer>>(){})))
    throw error(409, "正式课程与核验来源不一致，请重新核对");
   row.put("formal_monday", ZhongdeBellSchedule.FIRST_MONDAY.toString());
   offerings.computeIfAbsent((String)row.get("course_id"), ignored -> new ArrayList<>()).add(row);
  }

  var students = new TreeSet<String>();
  var publicationRows = new ArrayList<Map<String,Object>>();
  int lessons = 0;
  for (var offering : offerings.entrySet()) {
   String course = offering.getKey();
   var sourceRows = offering.getValue();
   var anchor = sourceRows.get(0);
   var scopeClasses = sourceRows.stream().map(row -> (String)row.get("source_class")).distinct().sorted().toList();
   var mapped = db.queryForList("SELECT class_id FROM teaching_intake_candidates "
       + "WHERE school_id=? AND published_course_id=? ORDER BY class_id", String.class, school, course);
   if (!mapped.equals(scopeClasses) || !scopeClasses.contains(anchor.get("formal_class")))
    throw error(409, "请核验同一合班课次的全部班级");
   String scopeSlots = String.join(",", Collections.nCopies(scopeClasses.size(), "?"));
   var scopeArguments = new ArrayList<Object>(List.of(course, school, school));
   scopeArguments.addAll(scopeClasses);
   // An untouched row retained after a source correction is excluded from the teacher's roster.
   int outside = db.queryForObject("SELECT COUNT(*) FROM teaching_attendance a "
       + "JOIN teaching_lessons l ON l.id=a.lesson_id "
       + "LEFT JOIN teaching_attendance_scopes r ON r.lesson_id=a.lesson_id AND r.student_id=a.student_id "
       + "WHERE l.course_id=? AND (r.lesson_id IS NULL OR l.school_id<>? OR r.school_id<>? "
       + "OR (r.admin_class_id NOT IN (" + scopeSlots + ") "
       + "AND NOT (r.withdrawn=TRUE AND r.source='SOURCE_CORRECTION' AND a.status='UNKNOWN' "
       + "AND NOT EXISTS(SELECT 1 FROM teaching_attendance_audit h "
       + "WHERE h.lesson_id=a.lesson_id AND h.student_id=a.student_id))))", Integer.class, scopeArguments.toArray());
   if (outside != 0) throw error(409, "任课名单超出核验班级，请重新核对");
   var members = rows("SELECT m.student_id, s.class_id FROM teaching_course_members m "
       + "LEFT JOIN teaching_students s ON s.id=m.student_id AND s.school_id=m.school_id "
       + "WHERE m.course_id=? AND m.school_id=? AND m.active=TRUE ORDER BY m.student_id", course, school);
   if (members.isEmpty() || members.size() > 300 || members.stream().anyMatch(row ->
       row.get("class_id") == null || !scopeClasses.contains(row.get("class_id"))))
    throw error(409, "任课名单尚未核验");
   var memberIds = members.stream().map(row -> (String)row.get("student_id")).toList();
   students.addAll(memberIds);
   anchor.put("member_ids", memberIds);
   anchor.put("roster_revision", db.queryForObject("SELECT revision FROM teaching_course_rosters "
       + "WHERE course_id=? AND school_id=?", Integer.class, course, school));
   var occurrences = rows("SELECT id,starts_at,ends_at,cancelled FROM teaching_lessons "
       + "WHERE course_id=? AND school_id=? ORDER BY id", course, school);
   for (var period : occurrences) for (String field : List.of("starts_at", "ends_at"))
    period.put(field, ((Timestamp)period.get(field)).toInstant().toString());
   anchor.put("lesson_scope", occurrences);
   lessons += occurrences.size();
   publicationRows.add(anchor);
  }
  String fingerprint = sha(json.writeValueAsString(List.of(school, input.username, input.teacherProfileId,
      classes, codes, selected)));
  return new Source(school, input.username, input.teacherProfileId, label, classes.get(0), codes,
      publicationRows, fingerprint, students.size(), lessons, "TEACHER", classes);
 }
 private Source classStaffSource(long school,Selection input){
  if(input.username==null||!input.username.matches("[a-z]{3,50}")||input.teachingCodes==null||!input.teachingCodes.isEmpty()||input.classIds.isEmpty()||input.classIds.size()>20||new HashSet<>(input.classIds).size()!=input.classIds.size())throw error(400,"请核对账号和明确班级范围");
  uuid(input.teacherProfileId);input.classIds.forEach(TeachingActivationService::uuid);
  var profiles=rows("SELECT label FROM teaching_staff_candidates WHERE id=? AND school_id=? AND kind=?",input.teacherProfileId,school,input.teachingRole);if(profiles.size()!=1)throw error(404,"身份档案不存在或不在本校");
  var classes=input.classIds.stream().sorted().toList();var args=new ArrayList<Object>(List.of(school,input.teacherProfileId));args.addAll(classes);String in=String.join(",",Collections.nCopies(classes.size(),"?"));
  var selected=rows("SELECT b.id,b.name,b.college FROM teaching_staff_candidate_scopes x JOIN teaching_classes b ON b.id=x.class_id AND b.school_id=x.school_id WHERE x.school_id=? AND x.candidate_id=? AND x.class_id IN ("+in+") ORDER BY b.id",args.toArray());if(selected.size()!=classes.size())throw error(404,"负责范围不存在或不在核验档案中");
  return classStaffScope(school,input,(String)profiles.get(0).get("label"),classes,selected);
 }
 private Source classStaffScope(long school,Selection input,String label,List<String> classes,List<Map<String,Object>> selected){
  String fingerprint=sha(json.writeValueAsString("SECRETARY".equals(input.teachingRole)?List.of(school,input.username,input.teacherProfileId,input.teachingRole,label,classes,selected):List.of(school,input.username,input.teacherProfileId,input.teachingRole,classes,selected)));
  String in=String.join(",",Collections.nCopies(classes.size(),"?"));
  var countArgs=new ArrayList<Object>(List.of(school));countArgs.addAll(classes);
  int students=db.queryForObject("SELECT COUNT(DISTINCT student_id) FROM teaching_intake_memberships WHERE school_id=? AND status='active' AND class_id IN ("+in+")",Integer.class,countArgs.toArray());
  // class_id is a compatibility anchor; the full reviewed scope is the explicit class_scope_json.
  return new Source(school,input.username,input.teacherProfileId,label,classes.get(0),List.of(),selected,fingerprint,students,0,input.teachingRole,classes);
 }
 /** A prepared secretary profile records an administrator's explicit selection, never an inferred identity. */
 private Source secretaryDraft(long school,SecretaryPlan input){
  if(input==null||input.username==null||!input.username.matches("[a-z]{3,50}")||input.classIds==null||input.classIds.isEmpty()||input.classIds.size()>20||new HashSet<>(input.classIds).size()!=input.classIds.size())throw error(400,"请核对书记账号和明确班级范围");
  String name=text(input.name,60);input.classIds.forEach(TeachingActivationService::uuid);var classes=input.classIds.stream().sorted().toList();
  String profile=TeachingIntakeService.id(school,"secretary-account",input.username);
  var existing=rows("SELECT school_id,label,kind FROM teaching_staff_candidates WHERE id=?",profile);
  if(!existing.isEmpty()&&(!Objects.equals(existing.get(0).get("label"),name)||!Objects.equals(existing.get(0).get("kind"),"SECRETARY")||((Number)existing.get(0).get("school_id")).longValue()!=school))throw error(409,"书记档案已变化，未覆盖");
  if(db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates WHERE school_id=? AND kind='SECRETARY' AND label=? AND id<>?",Integer.class,school,name,profile)>0)throw error(409,"存在同名书记档案，请核对，不重复建号");
  if(!existing.isEmpty()&&!db.queryForList("SELECT class_id FROM teaching_staff_candidate_scopes WHERE school_id=? AND candidate_id=? ORDER BY class_id",String.class,school,profile).equals(classes))throw error(409,"书记负责范围已变化，未覆盖");
  var args=new ArrayList<Object>(List.of(school));args.addAll(classes);String in=String.join(",",Collections.nCopies(classes.size(),"?"));
  var selected=rows("SELECT id,name,college FROM teaching_classes WHERE school_id=? AND id IN ("+in+") ORDER BY id",args.toArray());if(selected.size()!=classes.size())throw error(404,"班级不存在或不在本校");
  return classStaffScope(school,new Selection(input.username,profile,List.of(),"SECRETARY",classes),name,classes,selected);
 }
 @Transactional(readOnly=true) public Map<String,Object> previewSecretary(long actor,SecretaryPlan input){return preview(secretaryDraft(admin(actor),input));}
 @Transactional public Map<String,Object> provisionSecretary(long actor,SecretaryProvision input){
  long school=admin(actor);if(input==null)throw error(400,"创建资料缺失");uuid(input.requestId);lockSchool(school);var scope=secretaryDraft(school,input.plan);
  if(!scope.hash.equals(input.scopeHash))throw error(409,"书记负责范围已变化，请重新预览");
  if(db.queryForObject("SELECT COUNT(*) FROM teaching_staff_candidates WHERE id=?",Integer.class,scope.profile)==0){
   db.update("INSERT INTO teaching_staff_candidates(id,school_id,label,kind) VALUES(?,?,?,'SECRETARY')",scope.profile,school,scope.label);
   for(String clazz:scope.classes)db.update("INSERT INTO teaching_staff_candidate_scopes(candidate_id,school_id,class_id) VALUES(?,?,?)",scope.profile,school,clazz);
  }
  return provisionChecked(school,actor,new Provision(new Selection(scope.username,scope.profile,List.of(),"SECRETARY",scope.classes),scope.hash,input.requestId));
 }
 private Map<String,Object> preview(Source source){var result=new LinkedHashMap<String,Object>();result.put("username",source.username);result.put("sourceTeacher",source.label);result.put("classId",source.clazz);result.put("classIds",source.classes);result.put("teachingRole",source.role);result.put("teachingCodes",source.codes);result.put("courses","TEACHER".equals(source.role)?source.rows.stream().map(row->(String)row.get("course")).distinct().toList():List.of());result.put("arrangements","TEACHER".equals(source.role)?source.rows.size():0);result.put("lessons",source.lessons);result.put("students",source.students);result.put("scopeHash",source.hash);result.put("usernameAvailable",db.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(username)=?",Integer.class,source.username)==0);return result;}
 /** Internal administrative preparation only: never issues a secret, enables login, or grants data access. */
 @Transactional(readOnly=true) public Map<String,Object> previewDisabled(long actor,Selection input){return preview(source(checkedAdmin(actor),input));}
 @Transactional public Map<String,Object> provisionDisabled(long actor,Provision input){return provisionChecked(checkedAdmin(actor),actor,input);}
 @Transactional(readOnly=true) public Map<String,Object> preview(long actor,Selection input){return preview(source(admin(actor),input));}
 private void audit(long school,long user,long actor,String action,int revision,String evidence){db.update("INSERT INTO teaching_teacher_activation_audit VALUES(?,?,?,?,?,?,?,?)",UUID.randomUUID().toString(),school,user,actor,action,revision,evidence,Timestamp.from(clock.instant()));}
 @Transactional public Map<String,Object> provision(long actor,Provision input){return provisionChecked(admin(actor),actor,input);}
 private Map<String,Object> provisionChecked(long school,long actor,Provision input){if(input==null)throw error(400,"创建资料缺失");uuid(input.requestId);lockSchool(school);
  var previous=rows("SELECT p.*,u.username,u.status FROM teaching_pending_teacher_accounts p JOIN users u ON u.id=p.user_id WHERE p.school_id=? AND p.request_id=?",school,input.requestId);if(!previous.isEmpty()){var old=previous.get(0);if(input.selection==null||!Objects.equals(input.selection.teachingRole,old.get("teaching_role"))||!(input.selection.classIds.isEmpty()&&"TEACHER".equals(input.selection.teachingRole)||json.writeValueAsString(input.selection.classIds.stream().sorted().toList()).equals(old.get("class_scope_json")))||!Objects.equals(input.selection.username,old.get("username"))||!Objects.equals(input.selection.teacherProfileId,old.get("teacher_candidate_id"))||input.selection.teachingCodes==null||!json.writeValueAsString(input.selection.teachingCodes.stream().sorted().toList()).equals(old.get("teaching_codes_json"))||!Objects.equals(input.scopeHash,old.get("scope_sha256")))throw error(409,"请求编号已用于其他创建");return Map.of("userId",old.get("user_id"),"username",old.get("username"),"active",((Number)old.get("status")).intValue()==1);}
  var scope=source(school,input.selection);if(db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts WHERE school_id=? AND teacher_candidate_id=?",Integer.class,school,scope.profile)>0)throw error(409,"此档案已有待激活账号，未重复创建");if(!scope.hash.equals(input.scopeHash))throw error(409,"任课范围已变化，请重新预览");if(db.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(username)=?",Integer.class,scope.username)>0)throw error(409,"用户名已被使用，未改动已有账户");
  var key=new GeneratedKeyHolder();String unusable=passwords.encode(secret());try{db.update(connection->{var statement=connection.prepareStatement("INSERT INTO users(username,password_hash,nickname,school_id,role,status) VALUES(?,?,?,?,'STUDENT',0)",Statement.RETURN_GENERATED_KEYS);statement.setString(1,scope.username);statement.setString(2,unusable);statement.setString(3,scope.label);statement.setLong(4,school);return statement;},key);}catch(org.springframework.dao.DuplicateKeyException e){throw error(409,"用户名已被使用，未改动已有账户");}long user=Objects.requireNonNull(key.getKey()).longValue();
  db.update("INSERT INTO teaching_pending_teacher_accounts(user_id,school_id,teacher_candidate_id,class_id,teaching_codes_json,scope_sha256,created_by,request_id,created_at,teaching_role,class_scope_json) VALUES(?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP,?,?)",user,school,scope.profile,scope.clazz,json.writeValueAsString(scope.codes),scope.hash,actor,input.requestId,scope.role,json.writeValueAsString(scope.classes));audit(school,user,actor,"PROVISION_DISABLED",0,scope.hash);return Map.of("userId",user,"username",scope.username,"active",false);
 }
 private Map<String,Object> pending(long school,long user,boolean lock){var found=rows("SELECT p.*,u.username,u.status FROM teaching_pending_teacher_accounts p JOIN users u ON u.id=p.user_id AND u.school_id=p.school_id WHERE p.school_id=? AND p.user_id=?"+(lock?" FOR UPDATE":""),school,user);if(found.size()!=1)throw error(404,"待激活账号不存在或不在本校");return found.get(0);}
 private Selection selection(Map<String,Object> pending){String role=Objects.toString(pending.get("teaching_role"),"TEACHER");List<String> classes=pending.get("class_scope_json")==null?List.of((String)pending.get("class_id")):json.readValue((String)pending.get("class_scope_json"),new tools.jackson.core.type.TypeReference<List<String>>(){});return new Selection((String)pending.get("username"),(String)pending.get("teacher_candidate_id"),json.readValue((String)pending.get("teaching_codes_json"),new tools.jackson.core.type.TypeReference<List<String>>(){}),role,classes);}
 private Map<String,Object> requestStatus(long school,long user,boolean active){
  var requests=rows("SELECT revision,expires_at,consumed_at FROM teaching_teacher_activation_requests WHERE school_id=? AND user_id=?",school,user);var result=new LinkedHashMap<String,Object>();int revision=requests.isEmpty()?0:((Number)requests.get(0).get("revision")).intValue();Instant expires=requests.isEmpty()?null:((Timestamp)requests.get(0).get("expires_at")).toInstant();
  String state=active?"ACTIVATED":requests.isEmpty()?"NONE":requests.get(0).get("consumed_at")!=null?"CONSUMED":db.queryForObject("SELECT COUNT(*) FROM teaching_teacher_activation_audit WHERE school_id=? AND user_id=? AND revision=? AND action='REVOKE_LINK'",Integer.class,school,user,revision)>0?"REVOKED":!expires.isAfter(clock.instant())?"EXPIRED":"READY";
  result.put("active",active);result.put("revision",revision);result.put("expiresAt",expires==null?null:expires.toString());result.put("state",state);result.put("serverNow",clock.instant().toString());return result;
 }
 /** Admin-only read access to existing prepared accounts. This never provisions or issues a link. */
 @Transactional(readOnly=true) public Map<String,Object> accounts(long actor,int page,int size){
  long school=checkedAdmin(actor);if(page<0||page>10000||size<1||size>50)throw error(400,"账号分页参数无效");
  if(!enabled)return Map.of("enabled",false,"items",List.of(),"page",page,"total",0,"totalPages",0);
  int total=db.queryForObject("SELECT COUNT(*) FROM teaching_pending_teacher_accounts p JOIN users u ON u.id=p.user_id AND u.school_id=p.school_id WHERE p.school_id=?",Integer.class,school);
  var classes=new HashMap<String,String>();for(var row:rows("SELECT id,name FROM teaching_classes WHERE school_id=?",school))classes.put((String)row.get("id"),(String)row.get("name"));var items=new ArrayList<Map<String,Object>>();
  for(var row:rows("SELECT p.*,u.username,u.status,c.label FROM teaching_pending_teacher_accounts p JOIN users u ON u.id=p.user_id AND u.school_id=p.school_id JOIN teaching_staff_candidates c ON c.id=p.teacher_candidate_id AND c.school_id=p.school_id WHERE p.school_id=? ORDER BY p.created_at DESC,p.user_id DESC LIMIT ? OFFSET ?",school,size,page*size)){
   var choice=selection(row);long user=((Number)row.get("user_id")).longValue();var item=new LinkedHashMap<String,Object>();item.put("userId",user);item.put("username",choice.username);item.put("sourceTeacher",row.get("label"));item.put("selection",choice);item.put("classes",choice.classIds.stream().map(id->Map.of("id",id,"name",classes.getOrDefault(id,"班级资料待核对"))).toList());item.putAll(requestStatus(school,user,((Number)row.get("status")).intValue()==1));items.add(item);
  }
  return Map.of("enabled",true,"items",items,"page",page,"total",total,"totalPages",(total+size-1)/size);
 }
 @Transactional(readOnly=true) public Map<String,Object> status(long actor,long user){long school=admin(actor);var p=pending(school,user,false);var result=new LinkedHashMap<String,Object>();result.put("username",p.get("username"));result.putAll(requestStatus(school,user,((Number)p.get("status")).intValue()==1));return result;}
 @Transactional public Map<String,Object> revoke(long actor,long user,Revoke input){
  long school=admin(actor);if(input==null||input.revision<1)throw error(400,"请先刷新激活状态");String evidence=text(input.evidenceRef,140);lockSchool(school);var p=pending(school,user,true);if(((Number)p.get("status")).intValue()!=0)throw error(409,"账号已启用，不能通过撤销链接停用账号");
  var requests=rows("SELECT revision,consumed_at FROM teaching_teacher_activation_requests WHERE school_id=? AND user_id=? FOR UPDATE",school,user);if(requests.size()!=1)throw error(404,"尚未签发激活链接");var old=requests.get(0);if(((Number)old.get("revision")).intValue()!=input.revision||old.get("consumed_at")!=null)throw error(409,"激活状态已变化，请刷新后核对");
  if(db.update("UPDATE teaching_teacher_activation_requests SET revision=revision+1,expires_at=? WHERE school_id=? AND user_id=? AND revision=? AND consumed_at IS NULL",Timestamp.from(clock.instant()),school,user,input.revision)!=1)throw error(409,"激活状态已变化");audit(school,user,actor,"REVOKE_LINK",input.revision+1,evidence);return status(actor,user);
 }
 @Transactional public Map<String,Object> issue(long actor,long user,Issue input){long school=admin(actor);if(input==null||!input.identityVerified||input.revision<0)throw error(400,"需独立核验账号本人及授课或负责范围");String evidence=text(input.evidenceRef,140);lockSchool(school);var p=pending(school,user,true);if(((Number)p.get("status")).intValue()!=0)throw error(409,"账号已启用，不会重新设密");var scope=source(school,selection(p));if(!scope.hash.equals(input.scopeHash))throw error(409,"任课范围已变化，请重新预览");
  var requests=rows("SELECT revision,consumed_at FROM teaching_teacher_activation_requests WHERE user_id=? AND school_id=? FOR UPDATE",user,school);int revision=requests.isEmpty()?0:((Number)requests.get(0).get("revision")).intValue();if(revision!=input.revision||!requests.isEmpty()&&requests.get(0).get("consumed_at")!=null)throw error(409,"激活状态已变化，请重新读取");String code=secret();Instant expires=clock.instant().atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate().plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant();
  if(requests.isEmpty())db.update("INSERT INTO teaching_teacher_activation_requests VALUES(?,?,?,?,?,?,?,?,?,NULL)",user,school,revision+1,sha(code),scope.hash,actor,evidence,Timestamp.from(clock.instant()),Timestamp.from(expires));else db.update("UPDATE teaching_teacher_activation_requests SET revision=?,token_hash=?,scope_sha256=?,reviewed_by=?,identity_evidence=?,reviewed_at=?,expires_at=? WHERE user_id=? AND school_id=?",revision+1,sha(code),scope.hash,actor,evidence,Timestamp.from(clock.instant()),Timestamp.from(expires),user,school);
  audit(school,user,actor,"IDENTITY_REVIEW_ISSUE",revision+1,evidence);return Map.of("code",code,"username",scope.username,"expiresAt",expires.toString(),"serverNow",clock.instant().toString(),"revision",revision+1);
 }
 private Map<String,Object> token(String code){ready();if(code==null||!code.matches("[A-Za-z0-9_-]{43}"))throw error(400,"激活链接无效或已过期");var found=rows("SELECT * FROM teaching_teacher_activation_requests WHERE token_hash=? AND consumed_at IS NULL AND expires_at>?",sha(code),Timestamp.from(clock.instant()));if(found.size()!=1)throw error(400,"激活链接无效或已过期");return found.get(0);}
 private void reviewer(Map<String,Object> request){if(db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND school_id=? AND status=1 AND role='ADMIN'",Integer.class,request.get("reviewed_by"),request.get("school_id"))!=1)throw error(400,"激活链接无效或已过期");}
 /** The random one-use code opens password setup only: no identity, JWT or refresh session is issued. */
 @Transactional(readOnly=true) public Map<String,Object> temporaryLogin(String username,String code){
  var request=token(code);reviewer(request);long school=((Number)request.get("school_id")).longValue(),user=((Number)request.get("user_id")).longValue();var p=pending(school,user,false);
  if(((Number)p.get("status")).intValue()!=0||!Objects.equals(p.get("username"),username))throw error(400,"临时口令无效或已过期");
  if(!source(school,selection(p)).hash.equals(request.get("scope_sha256")))throw error(400,"临时口令无效或已过期");
  return Map.of("requiresPasswordSetup",true,"username",p.get("username"),"expiresAt",((Timestamp)request.get("expires_at")).toInstant().toString(),"serverNow",clock.instant().toString());
 }
 @Transactional(readOnly=true) public Map<String,Object> previewCode(String code){var request=token(code);reviewer(request);long school=((Number)request.get("school_id")).longValue(),user=((Number)request.get("user_id")).longValue();var p=pending(school,user,false);if(((Number)p.get("status")).intValue()!=0)throw error(400,"激活链接无效或已过期");return Map.of("username",p.get("username"),"teachingRole",selection(p).teachingRole,"expiresAt",((Timestamp)request.get("expires_at")).toInstant().toString(),"policyVersion",PrivacyPolicyVersion.CURRENT);}
 @Transactional public void activate(Activation input){ready();if(input==null||!Boolean.TRUE.equals(input.privacyAccepted)||!PrivacyPolicyVersion.CURRENT.equals(input.policyVersion))throw error(400,"请阅读并同意当前隐私说明");AccountPasswordPolicy.validateNew(input.password);if(input.password.equals(input.code))throw error(400,"请设置与临时口令不同的本人密码");var initial=token(input.code);long school=((Number)initial.get("school_id")).longValue(),user=((Number)initial.get("user_id")).longValue();lockSchool(school);var p=pending(school,user,true);var request=token(input.code);reviewer(request);if(((Number)p.get("status")).intValue()!=0)throw error(400,"激活链接无效或已过期");var scope=source(school,selection(p));if(!scope.hash.equals(request.get("scope_sha256")))throw error(409,"任课信息已变化，请管理员重新核验");
  long reviewer=((Number)request.get("reviewed_by")).longValue();if(db.update("UPDATE users SET password_hash=?,status=1 WHERE id=? AND school_id=? AND status=0",passwords.encode(input.password),user,school)!=1)throw error(409,"账号状态已变化");db.update("INSERT INTO user_privacy_consents(user_id,policy_version) VALUES(?,?)",user,PrivacyPolicyVersion.CURRENT);
  var identity=identities.apply(user,new TeachingIdentityService.Apply(scope.role,0));String evidence="本人激活；管理员核验记录："+request.get("identity_evidence");identities.review(reviewer,identity.id(),new TeachingIdentityService.Review(identity.revision(),"APPROVE",evidence));
  if("TEACHER".equals(scope.role))for(var row:scope.rows){String[] times=ZhongdeBellSchedule.times(((Number)row.get("first_period")).intValue(),((Number)row.get("last_period")).intValue(),false,false);@SuppressWarnings("unchecked") List<String> members=(List<String>)row.get("member_ids");intake.publish(reviewer,(String)row.get("candidate_id"),new TeachingIntakeService.Approval(user,"",evidence,ZhongdeBellSchedule.FIRST_MONDAY,times[0],times[1],ZhongdeBellSchedule.TERM,members,true,false,false,true));}
  if(Set.of("COUNSELOR","SECRETARY").contains(scope.role)){
   if(responsibilities==null)throw error(503,"受控班级范围尚未启用");
   int revision=responsibilities.page(reviewer,user,scope.role,0,100).revision();
   for(String clazz:scope.classes){String key="SECRETARY".equals(scope.role)?TeachingSecretaryScope.PREFIX+clazz:clazz;responsibilities.change(reviewer,new TeachingResponsibilityService.Change(UUID.randomUUID().toString(),user,scope.role,key,revision++,"GRANT",evidence));}
  }
  if(db.update("UPDATE teaching_teacher_activation_requests SET consumed_at=? WHERE user_id=? AND school_id=? AND token_hash=? AND consumed_at IS NULL",Timestamp.from(clock.instant()),user,school,sha(input.code))!=1)throw error(409,"激活状态已变化");audit(school,user,user,"SELF_ACTIVATION",((Number)request.get("revision")).intValue(),"基于管理员审核生效；"+scope.hash);
 }
}
