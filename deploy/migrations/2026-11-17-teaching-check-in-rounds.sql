CREATE TABLE IF NOT EXISTS teaching_check_in_rounds (
    lesson_id VARCHAR(36) PRIMARY KEY,
    round_id VARCHAR(36) NOT NULL UNIQUE,
    school_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    authority VARCHAR(64) NOT NULL,
    lesson_signature CHAR(64) NOT NULL,
    method VARCHAR(8) NOT NULL,
    started_at TIMESTAMP(6) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    proof VARBINARY(512) NOT NULL,
    INDEX ix_check_in_round_expiry (expires_at),
    CONSTRAINT fk_check_in_round_lesson FOREIGN KEY (lesson_id) REFERENCES teaching_lessons(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS teaching_check_in_attempts (
    round_id VARCHAR(36) NOT NULL,
    student_id VARCHAR(36) NOT NULL,
    failures TINYINT NOT NULL,
    PRIMARY KEY (round_id, student_id),
    CONSTRAINT fk_check_in_attempt_round FOREIGN KEY (round_id) REFERENCES teaching_check_in_rounds(round_id) ON DELETE CASCADE,
    CONSTRAINT fk_check_in_attempt_student FOREIGN KEY (student_id) REFERENCES teaching_students(id) ON DELETE CASCADE
);
