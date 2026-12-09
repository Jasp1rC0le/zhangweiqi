-- After 2026-11-03-zhongde-corrections.sql. No existing identities or claims are changed.
-- A submitted name is matching data, never proof of account ownership or an access grant.
CREATE TABLE IF NOT EXISTS teaching_claim_name_evidence (
 school_id BIGINT NOT NULL,user_id BIGINT NOT NULL,revision INT NOT NULL,
 student_number VARCHAR(40) NOT NULL,claimed_name VARCHAR(100) NOT NULL,
 recorded_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(school_id,user_id,revision),FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
);
