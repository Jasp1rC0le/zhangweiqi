package com.campusai.teaching;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataAccessException;

/** Resolve a reviewed identifier before a separate credential check. */
@Service
public class AcademicLoginResolver {
    private static final String VERIFIED_STUDENT = """
            SELECT DISTINCT s.user_id FROM teaching_students s
            JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id AND u.status=1
            WHERE s.student_number=? %s
              AND (NOT EXISTS (SELECT 1 FROM teaching_intake_memberships m WHERE m.school_id=s.school_id AND m.student_id=s.id)
                   OR 1=(SELECT COUNT(*) FROM teaching_intake_memberships m WHERE m.school_id=s.school_id AND m.student_id=s.id
                         AND m.status='active'))
              AND EXISTS (
                SELECT 1 FROM teaching_binding_audit a
                JOIN users reviewer ON reviewer.id=a.actor_id AND reviewer.school_id=a.school_id
                WHERE a.school_id=s.school_id AND a.student_id=s.id AND a.new_user_id=s.user_id
                  AND (reviewer.role='ADMIN' AND a.actor_id<>s.user_id
                    OR a.actor_id=s.user_id AND a.old_user_id IS NULL AND EXISTS (
                        SELECT 1 FROM teaching_student_claims c
                        JOIN teaching_claim_versions v ON v.school_id=c.school_id AND v.user_id=c.user_id
                        JOIN teaching_claim_audit proof ON proof.school_id=c.school_id AND proof.user_id=c.user_id AND proof.revision=v.revision
                        WHERE c.school_id=s.school_id AND c.user_id=s.user_id AND c.student_number=s.student_number
                          AND c.status='APPROVED' AND c.reviewer_id=s.user_id AND c.evidence_ref='SCHOOL_LOGIN_VERIFIED'
                          AND proof.action='ACADEMIC_LINK' AND proof.actor_id=s.user_id AND proof.student_number=s.student_number
                          AND proof.status='APPROVED' AND proof.evidence_ref='SCHOOL_LOGIN_VERIFIED'
                    ))
              )
            LIMIT 2
            """;
    private static final String STUDENT_SIGN_IN_ONLY = """
            AND u.role='STUDENT'
            AND NOT EXISTS (
                SELECT 1 FROM teaching_identities i
                WHERE i.school_id=s.school_id AND i.user_id=s.user_id AND i.status='APPROVED'
                    AND i.requested_role<>'STUDENT'
            )
            AND NOT EXISTS (
                SELECT 1 FROM teaching_grants g
                WHERE g.school_id=s.school_id AND g.user_id=s.user_id AND g.view_role<>'STUDENT'
            )
            """;
    private final JdbcTemplate db;
    private final boolean enabled;
    public AcademicLoginResolver(JdbcTemplate db,@Value("${app.teaching.intake-enabled:false}") boolean enabled){this.db=db;this.enabled=enabled;}
    public Long resolve(String identifier,String type){
        if(!enabled||identifier==null||identifier.isBlank())return null;
        try {
            List<Long> ids;
            if("EMPLOYEE".equals(type)){
                if(identifier.startsWith("ACCOUNT:"))return null;
                ids=db.queryForList("SELECT DISTINCT v.user_id FROM teaching_verified_staff v JOIN users u ON u.id=v.user_id AND u.school_id=v.school_id AND u.status=1 JOIN teaching_identities i ON i.user_id=u.id AND i.school_id=u.school_id AND i.requested_role='TEACHER' AND i.status='APPROVED' WHERE v.employee_number=? AND v.reviewer_id<>v.user_id AND LENGTH(TRIM(v.evidence_ref))>0 LIMIT 2",Long.class,identifier);
            }else if("STUDENT".equals(type) || "ACADEMIC".equals(type)){
                ids=db.queryForList(VERIFIED_STUDENT.formatted("ACADEMIC".equals(type) ? STUDENT_SIGN_IN_ONLY : ""),Long.class,identifier);
            }else return null;
            return ids.size()==1?ids.get(0):null;
        }catch(DataAccessException unavailable){return null;}
    }
}
