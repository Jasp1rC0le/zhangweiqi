-- Explicit local/reviewed migration. Never auto-applied to a live database.
CREATE TABLE IF NOT EXISTS teaching_intake_memberships (
 school_id BIGINT NOT NULL, student_id VARCHAR(36) NOT NULL, class_id VARCHAR(36) NOT NULL,
 status VARCHAR(20) NOT NULL, destination_class_id VARCHAR(36) NULL, effective_date DATE NULL,
 PRIMARY KEY(school_id,student_id,class_id), FOREIGN KEY(student_id) REFERENCES teaching_students(id)
);
CREATE TABLE IF NOT EXISTS teaching_intake_candidates (
 id VARCHAR(36) PRIMARY KEY, school_id BIGINT NOT NULL, class_id VARCHAR(36) NOT NULL,
 course VARCHAR(100) NOT NULL, teaching_code VARCHAR(80) NOT NULL, teacher_label VARCHAR(100) NOT NULL,
 weekday INT NOT NULL, first_period INT NOT NULL,last_period INT NOT NULL,weeks VARCHAR(100) NOT NULL,room VARCHAR(100) NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING', published_course_id VARCHAR(36) NULL,
 UNIQUE(school_id,id)
);
CREATE TABLE IF NOT EXISTS teaching_verified_staff (
 school_id BIGINT NOT NULL, user_id BIGINT NOT NULL, employee_number VARCHAR(80) NOT NULL,
 reviewer_id BIGINT NOT NULL,evidence_ref VARCHAR(200) NOT NULL,
 PRIMARY KEY(school_id,user_id),UNIQUE(school_id,employee_number),FOREIGN KEY(user_id) REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS teaching_intake_reviews (
 candidate_id VARCHAR(36) PRIMARY KEY,school_id BIGINT NOT NULL,reviewer_id BIGINT NOT NULL,
 teacher_id BIGINT NOT NULL,evidence_ref VARCHAR(200) NOT NULL,reviewed_at TIMESTAMP NOT NULL
);
CREATE TABLE IF NOT EXISTS teaching_staff_candidates (
 id VARCHAR(36) PRIMARY KEY,school_id BIGINT NOT NULL,label VARCHAR(100) NOT NULL,
 kind VARCHAR(16) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'UNCLAIMED',UNIQUE(school_id,kind,label)
);
CREATE TABLE IF NOT EXISTS teaching_staff_candidate_scopes (
 candidate_id VARCHAR(36) NOT NULL,school_id BIGINT NOT NULL,class_id VARCHAR(36) NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING',PRIMARY KEY(candidate_id,class_id)
);
