CREATE TABLE IF NOT EXISTS teaching_bulk_attendance_receipts (
    school_id BIGINT NOT NULL,
    lesson_id VARCHAR(36) NOT NULL,
    actor_id BIGINT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    revision INT NOT NULL,
    class_id VARCHAR(36),
    recorded_count INT NOT NULL,
    PRIMARY KEY (lesson_id, actor_id, request_id),
    FOREIGN KEY (lesson_id) REFERENCES teaching_lessons(id) ON DELETE CASCADE
);
