CREATE TABLE IF NOT EXISTS teaching_bulk_attendance_undo (
    school_id BIGINT NOT NULL,
    lesson_id VARCHAR(36) NOT NULL,
    actor_id BIGINT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    member_ids MEDIUMTEXT NOT NULL,
    undone_revision INT NULL,
    PRIMARY KEY (lesson_id, actor_id, request_id),
    CONSTRAINT fk_bulk_undo_receipt FOREIGN KEY (lesson_id, actor_id, request_id)
        REFERENCES teaching_bulk_attendance_receipts(lesson_id, actor_id, request_id) ON DELETE CASCADE
);
