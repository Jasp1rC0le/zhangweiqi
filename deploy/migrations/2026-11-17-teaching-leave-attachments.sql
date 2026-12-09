CREATE TABLE IF NOT EXISTS teaching_leave_attachments (
    id VARCHAR(36) PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    day_application_id VARCHAR(36) NULL,
    lesson_request_id VARCHAR(36) NULL,
    sort_index INT NOT NULL,
    name VARCHAR(180) NOT NULL,
    byte_size INT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    content MEDIUMBLOB NOT NULL,
    CONSTRAINT chk_leave_attachment_parent CHECK ((day_application_id IS NULL) <> (lesson_request_id IS NULL)),
    CONSTRAINT fk_leave_attachment_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_leave_attachment_day FOREIGN KEY (day_application_id) REFERENCES teaching_day_leave_applications(id),
    CONSTRAINT fk_leave_attachment_lesson FOREIGN KEY (lesson_request_id) REFERENCES teaching_attendance_requests(id),
    UNIQUE KEY uk_leave_attachment_day (day_application_id, sort_index),
    UNIQUE KEY uk_leave_attachment_lesson (lesson_request_id, sort_index)
);
