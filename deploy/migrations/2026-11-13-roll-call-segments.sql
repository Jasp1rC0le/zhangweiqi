-- Group metadata preserves the original timetable span while attendance uses two-period segments.
CREATE TABLE IF NOT EXISTS teaching_roll_call_segments (
 lesson_id VARCHAR(36) PRIMARY KEY,
 parent_id VARCHAR(36) NOT NULL,
 school_id BIGINT NOT NULL,
 original_start TIMESTAMP NOT NULL,
 original_end TIMESTAMP NOT NULL,
 segment_index INT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(lesson_id) REFERENCES teaching_lessons(id),
 INDEX idx_roll_call_group(school_id,parent_id)
);
CREATE TABLE IF NOT EXISTS teaching_roll_call_split_audit (
 operation_id VARCHAR(100) PRIMARY KEY,
 manifest_sha256 CHAR(64) NOT NULL,
 original_lessons INT NOT NULL,
 added_lessons INT NOT NULL,
 authorization_ref VARCHAR(300) NOT NULL,
 manifest_json MEDIUMTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
