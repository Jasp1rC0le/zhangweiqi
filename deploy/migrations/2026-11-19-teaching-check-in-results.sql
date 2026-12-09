CREATE TABLE IF NOT EXISTS teaching_check_in_round_results (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    round_id VARCHAR(36) NOT NULL UNIQUE,
    lesson_id VARCHAR(36) NOT NULL,
    school_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    lesson_signature CHAR(64) NOT NULL,
    method VARCHAR(8) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    closed_at TIMESTAMP(6) NULL,
    signed_count INT NOT NULL DEFAULT 0,
    INDEX ix_check_in_result_lesson (school_id, lesson_id, teacher_id, id),
    CONSTRAINT fk_check_in_result_lesson FOREIGN KEY (lesson_id) REFERENCES teaching_lessons(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS teaching_check_in_round_participants (
    round_id VARCHAR(36) NOT NULL,
    student_id VARCHAR(36) NOT NULL,
    PRIMARY KEY (round_id, student_id),
    CONSTRAINT fk_check_in_participant_round FOREIGN KEY (round_id) REFERENCES teaching_check_in_rounds(round_id) ON DELETE CASCADE,
    CONSTRAINT fk_check_in_participant_student FOREIGN KEY (student_id) REFERENCES teaching_students(id) ON DELETE CASCADE
);
