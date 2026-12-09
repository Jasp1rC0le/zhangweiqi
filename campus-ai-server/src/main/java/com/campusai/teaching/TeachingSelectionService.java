package com.campusai.teaching;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
/** Student requests never authenticate a person. Only independent admin review binds a roster. */
@Service
public class TeachingSelectionService {
 private final JdbcTemplate db;private final TeachingService teaching;private final boolean enabled;
 public TeachingSelectionService(JdbcTemplate db,TeachingService teaching,@Value("${app.teaching.intake-enabled:false}") boolean enabled){this.db=db;this.teaching=teaching;this.enabled=enabled;}
 public record Claim(String studentNumber,Integer revision,String studentName){public Claim(String number){this(number,0,null);}public Claim(String number,Integer revision){this(number,revision,null);}} public record Review(boolean approved,String evidenceRef,Integer revision){public Review(boolean approved,String evidenceRef){this(approved,evidenceRef,1);}}
 private static ResponseStatusException error(int code,String text){return new ResponseStatusException(HttpStatus.valueOf(code),text);}
 private static String text(String s,int max){if(s==null||s.isBlank()||s.length()>max||s.chars().anyMatch(Character::isISOControl))throw error(400,"核验资料无效");return s.trim();}
 private long school(long actor,boolean admin){if(!enabled)throw error(503,"学籍核验暂未开放");var rows=db.queryForList("SELECT school_id,role FROM users WHERE id=? AND status=1 AND school_id>0",actor);if(rows.isEmpty()||(admin&&!"ADMIN".equals(rows.get(0).get("role"))))throw error(403,"无权执行此操作");return ((Number)rows.get(0).get("school_id")).longValue();}
 private void lock(long school){db.queryForList("SELECT id FROM users WHERE school_id=? AND role='ADMIN' ORDER BY id FOR UPDATE",school);}
 private static List<Map<String,Object>> normalized(List<Map<String,Object>> rows){return rows.stream().map(r->{Map<String,Object> n=new LinkedHashMap<>();r.forEach((k,v)->n.put(k.toLowerCase(Locale.ROOT),v));return n;}).toList();}
 private List<Map<String,Object>> bound(long school,long actor){
  // Multiple teaching memberships can share one already verified student identity.
  // A lone active membership also supports older rosters with a different class anchor.
  return normalized(db.queryForList("""
      SELECT s.id,m.class_id
      FROM teaching_students s
      JOIN teaching_intake_memberships m
        ON m.school_id=s.school_id AND m.student_id=s.id AND m.status='active'
      WHERE s.school_id=? AND s.user_id=?
        AND (m.class_id=s.class_id OR NOT EXISTS (
          SELECT 1 FROM teaching_intake_memberships other
          WHERE other.school_id=m.school_id AND other.student_id=m.student_id
            AND other.status='active' AND other.class_id<>m.class_id
        ))
      """,school,actor));
 }
 public boolean nameClaimsAvailable(){return Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)connection->{try(var tables=connection.getMetaData().getTables(connection.getCatalog(),connection.getSchema(),null,null)){while(tables.next())if("teaching_claim_name_evidence".equalsIgnoreCase(tables.getString("TABLE_NAME")))return true;return false;}}));}
 private String claimName(long school,long actor){if(!nameClaimsAvailable())return "";var names=db.queryForList("SELECT claimed_name FROM teaching_claim_name_evidence WHERE school_id=? AND user_id=? ORDER BY revision DESC LIMIT 1",String.class,school,actor);return names.isEmpty()?"":names.get(0);}
 private void nameEvidence(long school,long actor,int revision,String number,String name){if(nameClaimsAvailable())db.update("INSERT INTO teaching_claim_name_evidence(school_id,user_id,revision,student_number,claimed_name) VALUES(?,?,?,?,?)",school,actor,revision,number,name);}
 public Map<String,Object> mine(long actor){
  if(!enabled)return Map.of("enabled",false);long school=school(actor,false);var rows=bound(school,actor);
  var claims=db.queryForList("SELECT status FROM teaching_student_claims WHERE school_id=? AND user_id=?",String.class,school,actor);
  // An independently maintained class roster can also verify attendance identity.
  if(rows.isEmpty()){
   var manual=normalized(db.queryForList("SELECT s.id,s.name,s.student_number,b.name AS class_name FROM teaching_students s JOIN teaching_classes b ON b.id=s.class_id AND b.school_id=s.school_id WHERE s.school_id=? AND s.user_id=? AND NOT EXISTS(SELECT 1 FROM teaching_intake_memberships m WHERE m.student_id=s.id AND m.school_id=s.school_id)",school,actor));
   if(manual.size()==1&&db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE school_id=? AND user_id=?",Integer.class,school,actor)==1){var identity=new LinkedHashMap<>(manual.get(0));identity.remove("id");return Map.of("enabled",true,"bound",true,"claimStatus","ADMIN_BOUND","identity",identity,"options",List.of(),"selected","","changeRequests",List.of());}
  }
  if(rows.size()!=1)return Map.of("enabled",true,"bound",false,"claimStatus",claims.isEmpty()?"NONE":claims.get(0),"claimRevision",claimVersion(school,actor),"claimNumber",ownClaimNumber(school,actor),"claimName",claimName(school,actor),"nameClaimsAvailable",nameClaimsAvailable(),"options",List.of(),"selected","");
  String id=(String)rows.get(0).get("id"),clazz=(String)rows.get(0).get("class_id");
  var identity=normalized(db.queryForList("SELECT s.name,s.student_number,b.name AS class_name FROM teaching_students s JOIN teaching_classes b ON b.id=? AND b.school_id=s.school_id WHERE s.id=? AND s.school_id=? AND s.user_id=?",clazz,id,school,actor)).get(0);
  return Map.of("enabled",true,"bound",true,"claimStatus",claims.isEmpty()?"ADMIN_BOUND":claims.get(0),"identity",identity,"options",List.of(),"selected","","changeRequests",List.of());
 }
 private int claimVersion(long school,long user){var rows=db.queryForList("SELECT revision FROM teaching_claim_versions WHERE school_id=? AND user_id=?",Integer.class,school,user);return rows.isEmpty()?0:rows.get(0);}
 private String ownClaimNumber(long school,long user){var rows=db.queryForList("SELECT student_number FROM teaching_student_claims WHERE school_id=? AND user_id=?",String.class,school,user);return rows.isEmpty()?"":rows.get(0);}
 private void auditClaim(long school,long user,long actor,int revision,String action,String number,String status,String evidence){
  if(revision==1)db.update("INSERT INTO teaching_claim_versions VALUES(?,?,?)",school,user,revision);else db.update("UPDATE teaching_claim_versions SET revision=? WHERE school_id=? AND user_id=?",revision,school,user);
  db.update("INSERT INTO teaching_claim_audit(id,school_id,user_id,revision,actor_id,action,student_number,status,evidence_ref) VALUES(?,?,?,?,?,?,?,?,?)",UUID.randomUUID().toString(),school,user,revision,actor,action,number,status,evidence);
 }
 @Transactional public void claim(long actor,Claim input){
  long school=school(actor,false);lock(school);if(input==null||input.revision==null||input.revision<0)throw error(400,"请读取最新申请后填写学号");String number=text(input.studentNumber,40);TeachingAcademicIdentifiers.requireStudentNumber(number);String name=input.studentName==null?"":text(input.studentName,100);if(input.studentName!=null&&!nameClaimsAvailable())throw error(503,"学籍姓名核验尚未开放，本次未提交");
  if(db.queryForObject("SELECT COUNT(*) FROM teaching_students WHERE school_id=? AND user_id=?",Integer.class,school,actor)>0)throw error(409,"已绑定学籍不能自行更换，需管理员独立核验");
  var old=db.queryForList("SELECT status,student_number FROM teaching_student_claims WHERE school_id=? AND user_id=?",school,actor);int revision=claimVersion(school,actor);
  if(!old.isEmpty()){
   String status=(String)old.get(0).get("status");
   if("APPROVED".equals(status))throw error(409,"已审核身份不能自行重新绑定");
   if("PENDING".equals(status)&&number.equals(old.get(0).get("student_number"))&&(input.studentName==null||name.equals(claimName(school,actor)))&&(input.revision==revision||input.revision==revision-1))return;
   if(!Set.of("PENDING","REJECTED").contains(status)||input.revision!=revision)throw error(409,"申请已变化，请重新读取后更正");
   db.update("UPDATE teaching_student_claims SET student_number=?,status='PENDING',reviewer_id=NULL,evidence_ref=NULL WHERE school_id=? AND user_id=?",number,school,actor);
   auditClaim(school,actor,actor,revision+1,"REJECTED".equals(status)?"RESUBMIT":"CORRECT",number,"PENDING",null);nameEvidence(school,actor,revision+1,number,name);
  }else{
   if(input.revision!=0)throw error(409,"申请版本无效");
   db.update("INSERT INTO teaching_student_claims(school_id,user_id,student_number) VALUES(?,?,?)",school,actor,number);auditClaim(school,actor,actor,1,"SUBMIT",number,"PENDING",null);nameEvidence(school,actor,1,number,name);
  }
 }
 public List<Map<String,Object>> claims(long actor){long school=school(actor,true);var result=normalized(db.queryForList("SELECT c.user_id,c.student_number,c.status,u.username,v.revision FROM teaching_student_claims c JOIN users u ON u.id=c.user_id AND u.school_id=c.school_id JOIN teaching_claim_versions v ON v.school_id=c.school_id AND v.user_id=c.user_id WHERE c.school_id=? AND c.status='PENDING' ORDER BY c.user_id LIMIT 300",school));var names=new HashMap<Long,String>();if(nameClaimsAvailable())for(var row:normalized(db.queryForList("SELECT n.user_id,n.claimed_name FROM teaching_claim_name_evidence n WHERE n.school_id=? AND n.revision=(SELECT MAX(x.revision) FROM teaching_claim_name_evidence x WHERE x.school_id=n.school_id AND x.user_id=n.user_id)",school)))names.put(((Number)row.get("user_id")).longValue(),(String)row.get("claimed_name"));for(var row:result)row.put("claimed_name",names.getOrDefault(((Number)row.get("user_id")).longValue(),""));return result;}
 @Transactional public void review(long actor,long target,Review in){
  long school=school(actor,true);lock(school);if(in==null||actor==target)throw error(403,"需独立管理员核验");String evidence=text(in.evidenceRef,200);
  var claims=db.queryForList("SELECT student_number,status,reviewer_id,evidence_ref FROM teaching_student_claims WHERE school_id=? AND user_id=? FOR UPDATE",school,target);int revision=claimVersion(school,target);
  if(in.revision==null||in.revision<1||claims.isEmpty())throw error(409,"申请已变化，请刷新");var old=claims.get(0);String next=in.approved?"APPROVED":"REJECTED";
  if(next.equals(old.get("status"))&&in.revision==revision-1&&Objects.equals(old.get("evidence_ref"),evidence)&&old.get("reviewer_id") instanceof Number n&&n.longValue()==actor)return;
  if(!"PENDING".equals(old.get("status"))||in.revision!=revision)throw error(409,"申请已更正或审核，请刷新后重新核验");
  if(in.approved){var rows=normalized(db.queryForList("SELECT s.id,s.user_id,s.name FROM teaching_students s JOIN teaching_intake_memberships m ON m.student_id=s.id AND m.school_id=s.school_id WHERE s.school_id=? AND s.student_number=? AND m.status='active'",school,old.get("student_number")));if(rows.size()!=1||rows.get(0).get("user_id")!=null)throw error(409,"学籍不存在、活跃班级不唯一、已转出或已绑定，需人工复核");String requestedName=claimName(school,target);if(!requestedName.isBlank()&&!requestedName.equals(rows.get(0).get("name")))throw error(409,"申请资料不一致，请核验后更正，不会自动绑定");teaching.bindMember(actor,(String)rows.get(0).get("id"),new TeachingService.AccountBinding(target,null));}
  db.update("UPDATE teaching_student_claims SET status=?,reviewer_id=?,evidence_ref=? WHERE school_id=? AND user_id=?",next,actor,evidence,school,target);
  auditClaim(school,target,actor,revision+1,in.approved?"APPROVE":"REJECT",(String)old.get("student_number"),next,evidence);
 }
}
