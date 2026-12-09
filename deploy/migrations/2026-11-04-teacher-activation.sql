-- Opt-in teacher activation. No accounts or grants are seeded by this migration.
CREATE TABLE IF NOT EXISTS teaching_pending_teacher_accounts (
 user_id BIGINT PRIMARY KEY,school_id BIGINT NOT NULL,
 teacher_candidate_id VARCHAR(36) NOT NULL,class_id VARCHAR(36) NOT NULL,
 teaching_codes_json TEXT NOT NULL,scope_sha256 CHAR(64) NOT NULL,
 created_by BIGINT NOT NULL,request_id VARCHAR(36) NOT NULL,
 created_at TIMESTAMP NOT NULL,UNIQUE(school_id,request_id),
 FOREIGN KEY(user_id) REFERENCES users(id),
 FOREIGN KEY(teacher_candidate_id) REFERENCES teaching_staff_candidates(id),
 FOREIGN KEY(class_id) REFERENCES teaching_classes(id)
);
CREATE TABLE IF NOT EXISTS teaching_teacher_activation_requests (
 user_id BIGINT PRIMARY KEY,school_id BIGINT NOT NULL,
 revision INT NOT NULL,token_hash CHAR(64) NOT NULL UNIQUE,
 scope_sha256 CHAR(64) NOT NULL,reviewed_by BIGINT NOT NULL,
 identity_evidence VARCHAR(140) NOT NULL,reviewed_at TIMESTAMP NOT NULL,
 expires_at TIMESTAMP NOT NULL,consumed_at TIMESTAMP NULL,
 FOREIGN KEY(user_id) REFERENCES teaching_pending_teacher_accounts(user_id)
);
CREATE TABLE IF NOT EXISTS teaching_teacher_activation_audit (
 id VARCHAR(36) PRIMARY KEY,school_id BIGINT NOT NULL,user_id BIGINT NOT NULL,
 actor_id BIGINT NOT NULL,action VARCHAR(24) NOT NULL,revision INT NOT NULL,
 evidence_ref VARCHAR(200) NOT NULL,recorded_at TIMESTAMP NOT NULL,
 FOREIGN KEY(user_id) REFERENCES users(id)
);
