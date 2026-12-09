-- Source verification is independent from account identity, enrollment and publication.
-- Apply explicitly after backup. This table grants no access to a course or person.
CREATE TABLE IF NOT EXISTS teaching_intake_source_checks (
 candidate_id VARCHAR(36) PRIMARY KEY,
 school_id BIGINT NOT NULL,
 source_sha256 CHAR(64) NOT NULL,
 fields_sha256 CHAR(64) NOT NULL,
 evidence_ref VARCHAR(200) NOT NULL,
 checked_by VARCHAR(80) NOT NULL,
 checked_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(candidate_id) REFERENCES teaching_intake_candidates(id)
);
