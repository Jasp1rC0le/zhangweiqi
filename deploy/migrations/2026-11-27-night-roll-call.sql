-- Additive local migration. Apply after the teaching and day-leave schemas.
CREATE TABLE IF NOT EXISTS teaching_night_roll_call_rounds (
    id VARCHAR(36) PRIMARY KEY,
    school_id BIGINT NOT NULL,
    class_id VARCHAR(36) NOT NULL,
    night_date DATE NOT NULL,
    opened_by BIGINT NOT NULL,
    opened_at DATETIME(6) NOT NULL,
    closes_at DATETIME(6) NOT NULL,
    UNIQUE KEY night_roll_call_class_date (school_id, class_id, night_date),
    FOREIGN KEY (class_id) REFERENCES teaching_classes(id)
);

CREATE TABLE IF NOT EXISTS teaching_night_roll_call_members (
    round_id VARCHAR(36) NOT NULL,
    student_id VARCHAR(36) NOT NULL,
    checked_at DATETIME(6) NULL,
    follow_up VARCHAR(16) NULL,
    follow_up_by BIGINT NULL,
    follow_up_at DATETIME(6) NULL,
    revision INT NOT NULL DEFAULT 0,
    PRIMARY KEY (round_id, student_id),
    KEY night_roll_call_student (student_id, round_id),
    FOREIGN KEY (round_id) REFERENCES teaching_night_roll_call_rounds(id) ON DELETE CASCADE,
    FOREIGN KEY (student_id) REFERENCES teaching_students(id)
);

CREATE TABLE IF NOT EXISTS teaching_night_roll_call_device_reviews (
    round_id VARCHAR(36) NOT NULL,
    student_id VARCHAR(36) NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    requester_id BIGINT NOT NULL,
    session_id VARCHAR(36) NOT NULL,
    device_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    review_code CHAR(6) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requested_at DATETIME(6) NOT NULL,
    PRIMARY KEY (round_id, student_id),
    UNIQUE KEY uq_night_device_review_id (request_id),
    UNIQUE KEY uq_night_device_review_code (round_id, review_code),
    UNIQUE KEY uq_night_device_review_browser (round_id, device_digest),
    KEY night_device_review_student (student_id),
    FOREIGN KEY (round_id, student_id)
        REFERENCES teaching_night_roll_call_members(round_id, student_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
