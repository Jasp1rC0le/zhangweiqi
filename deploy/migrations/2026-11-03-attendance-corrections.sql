-- Additive and repeatable. Existing attendance is never rewritten by this migration.
CREATE TABLE IF NOT EXISTS teaching_attendance_requests (
 id VARCHAR(36) PRIMARY KEY,
 school_id BIGINT NOT NULL,
 lesson_id VARCHAR(36) NOT NULL,
 student_id VARCHAR(36) NOT NULL,
 requester_id BIGINT NOT NULL,
 observed_revision INT NOT NULL,
 old_status VARCHAR(16) NOT NULL,
 requested_status VARCHAR(16) NOT NULL,
 request_kind VARCHAR(16) NOT NULL DEFAULT 'CORRECTION',
 reason VARCHAR(300) NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 pending_slot INT NULL DEFAULT 1,
 reviewer_id BIGINT NULL,
 response VARCHAR(300) NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 reviewed_at TIMESTAMP NULL,
 UNIQUE(school_id,lesson_id,student_id,pending_slot),
 INDEX idx_attendance_requests_queue(school_id,lesson_id,status,created_at),
 INDEX idx_attendance_requests_owner(school_id,requester_id,created_at),
 FOREIGN KEY(lesson_id) REFERENCES teaching_lessons(id),
 FOREIGN KEY(student_id) REFERENCES teaching_students(id)
);
