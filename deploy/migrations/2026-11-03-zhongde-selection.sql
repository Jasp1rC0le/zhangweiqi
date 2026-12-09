CREATE TABLE IF NOT EXISTS teaching_student_claims (
 school_id BIGINT NOT NULL,user_id BIGINT NOT NULL,student_number VARCHAR(40) NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING',reviewer_id BIGINT NULL,evidence_ref VARCHAR(200) NULL,
 PRIMARY KEY(school_id,user_id),FOREIGN KEY(user_id) REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS teaching_sport_offers (
 school_id BIGINT NOT NULL,class_id VARCHAR(36) NOT NULL,teaching_code VARCHAR(80) NOT NULL,
 reviewer_id BIGINT NOT NULL,evidence_ref VARCHAR(200) NOT NULL,
 PRIMARY KEY(school_id,class_id,teaching_code)
);
CREATE TABLE IF NOT EXISTS teaching_sport_choices (
 school_id BIGINT NOT NULL,student_id VARCHAR(36) NOT NULL,semester VARCHAR(40) NOT NULL,
 class_id VARCHAR(36) NOT NULL,teaching_code VARCHAR(80) NOT NULL,chosen_by BIGINT NOT NULL,
 chosen_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(school_id,student_id,semester),FOREIGN KEY(student_id) REFERENCES teaching_students(id)
);
