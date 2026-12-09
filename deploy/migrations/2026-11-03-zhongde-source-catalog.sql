-- Academic source catalog. These rows never grant an account attendance access.
CREATE TABLE IF NOT EXISTS teaching_source_courses (
 id VARCHAR(36) PRIMARY KEY,
 school_id BIGINT NOT NULL,
 semester VARCHAR(100) NOT NULL,
 teaching_code VARCHAR(80) NOT NULL,
 name VARCHAR(100) NOT NULL,
 evidence_ref VARCHAR(200) NOT NULL,
 linked_by BIGINT NULL,
 linked_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(school_id,semester,teaching_code)
);
CREATE TABLE IF NOT EXISTS teaching_source_course_links (
 candidate_id VARCHAR(36) PRIMARY KEY,
 school_id BIGINT NOT NULL,
 course_id VARCHAR(36) NOT NULL,
 teacher_candidate_id VARCHAR(36) NOT NULL,
 class_id VARCHAR(36) NOT NULL,
 fields_sha256 CHAR(64) NOT NULL,
 source_sha256 CHAR(64) NOT NULL,
 linked_by BIGINT NULL,
 linked_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(candidate_id) REFERENCES teaching_intake_candidates(id),
 FOREIGN KEY(course_id) REFERENCES teaching_source_courses(id),
 FOREIGN KEY(teacher_candidate_id) REFERENCES teaching_staff_candidates(id),
 FOREIGN KEY(class_id) REFERENCES teaching_classes(id),
 INDEX teaching_source_course_lookup(school_id,course_id,class_id)
);
-- Source-confirmed lessons may be administered before a real teacher account is verified.
-- A NULL teacher_id grants no teacher account access. Existing attendance is never rebuilt.
CREATE TABLE IF NOT EXISTS teaching_source_publications (
 candidate_id VARCHAR(36) PRIMARY KEY,
 school_id BIGINT NOT NULL,
 course_id VARCHAR(36) NOT NULL UNIQUE,
 class_id VARCHAR(36) NOT NULL,
 evidence_ref VARCHAR(200) NOT NULL,
 published_by BIGINT NULL,
 published_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(candidate_id) REFERENCES teaching_intake_candidates(id),
 FOREIGN KEY(course_id) REFERENCES teaching_courses(id),
 FOREIGN KEY(class_id) REFERENCES teaching_classes(id)
);
