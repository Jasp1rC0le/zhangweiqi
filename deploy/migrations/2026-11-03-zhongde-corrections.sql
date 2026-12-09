CREATE TABLE IF NOT EXISTS teaching_claim_versions (
 school_id BIGINT NOT NULL,user_id BIGINT NOT NULL,revision INT NOT NULL,
 PRIMARY KEY(school_id,user_id)
);
CREATE TABLE IF NOT EXISTS teaching_claim_audit (
 id VARCHAR(36) PRIMARY KEY,school_id BIGINT NOT NULL,user_id BIGINT NOT NULL,revision INT NOT NULL,
 actor_id BIGINT NOT NULL,action VARCHAR(20) NOT NULL,student_number VARCHAR(40) NOT NULL,
 status VARCHAR(16) NOT NULL,evidence_ref VARCHAR(200) NULL,recorded_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(school_id,user_id,revision)
);
INSERT INTO teaching_claim_versions(school_id,user_id,revision)
 SELECT c.school_id,c.user_id,1 FROM teaching_student_claims c
 WHERE NOT EXISTS(SELECT 1 FROM teaching_claim_versions v WHERE v.school_id=c.school_id AND v.user_id=c.user_id);
INSERT INTO teaching_claim_audit(id,school_id,user_id,revision,actor_id,action,student_number,status,evidence_ref)
 SELECT UUID(),c.school_id,c.user_id,v.revision,COALESCE(c.reviewer_id,c.user_id),'BASELINE',c.student_number,c.status,c.evidence_ref
 FROM teaching_student_claims c JOIN teaching_claim_versions v ON v.school_id=c.school_id AND v.user_id=c.user_id
 WHERE NOT EXISTS(SELECT 1 FROM teaching_claim_audit a WHERE a.school_id=c.school_id AND a.user_id=c.user_id);
CREATE TABLE IF NOT EXISTS teaching_sport_changes (
 id VARCHAR(36) PRIMARY KEY,school_id BIGINT NOT NULL,student_id VARCHAR(36) NOT NULL,
 semester VARCHAR(40) NOT NULL,class_id VARCHAR(36) NOT NULL,requester_id BIGINT NOT NULL,
 revision INT NOT NULL,old_code VARCHAR(80) NOT NULL,new_code VARCHAR(80) NOT NULL,
 reason VARCHAR(200) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 reviewer_id BIGINT NULL,evidence_ref VARCHAR(200) NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,reviewed_at TIMESTAMP NULL,
 UNIQUE(school_id,student_id,semester,revision),FOREIGN KEY(student_id) REFERENCES teaching_students(id)
);
CREATE TABLE IF NOT EXISTS teaching_schedule_locks (school_id BIGINT PRIMARY KEY);
