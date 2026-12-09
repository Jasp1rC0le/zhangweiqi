-- Additive: date-range applications own linked, existing per-lesson receipts.
-- No existing attendance, approvals or identities are rewritten.
CREATE TABLE IF NOT EXISTS teaching_day_leave_applications (
 id VARCHAR(36) PRIMARY KEY,
 school_id BIGINT NOT NULL,
 student_id VARCHAR(36) NOT NULL,
 requester_id BIGINT NOT NULL,
 class_id VARCHAR(36) NOT NULL,
 from_date DATE NOT NULL,
 to_date DATE NOT NULL,
 days INT NOT NULL,
 approval_role VARCHAR(16) NOT NULL,
 leave_type VARCHAR(16) NOT NULL,
 reason VARCHAR(300) NOT NULL,
 request_kind VARCHAR(16) NOT NULL DEFAULT 'LEAVE',
 parent_id VARCHAR(36) NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 revision INT NOT NULL DEFAULT 0,
 reviewer_id BIGINT NULL,
 response VARCHAR(300) NOT NULL DEFAULT '',
 created_at TIMESTAMP NOT NULL,
 reviewed_at TIMESTAMP NULL,
 FOREIGN KEY(student_id) REFERENCES teaching_students(id),
 FOREIGN KEY(class_id) REFERENCES teaching_classes(id),
 INDEX idx_day_leave_owner(school_id,requester_id,created_at),
 INDEX idx_day_leave_queue(school_id,class_id,status,approval_role),
 INDEX idx_day_leave_dates(school_id,student_id,from_date,to_date,status)
);
CREATE TABLE IF NOT EXISTS teaching_day_leave_lessons (
 application_id VARCHAR(36) NOT NULL,
 lesson_id VARCHAR(36) NOT NULL,
 request_id VARCHAR(36) NOT NULL,
 PRIMARY KEY(application_id,lesson_id),
 UNIQUE(request_id),
 FOREIGN KEY(application_id) REFERENCES teaching_day_leave_applications(id),
 FOREIGN KEY(lesson_id) REFERENCES teaching_lessons(id),
 FOREIGN KEY(request_id) REFERENCES teaching_attendance_requests(id)
);
