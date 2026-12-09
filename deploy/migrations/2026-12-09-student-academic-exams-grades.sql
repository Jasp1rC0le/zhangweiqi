-- Additive migration: persist authenticated student's own exam schedule and official grades synced from school academic system.
CREATE TABLE IF NOT EXISTS student_academic_exams (
    user_id BIGINT NOT NULL PRIMARY KEY,
    semester_name VARCHAR(120) NOT NULL DEFAULT '',
    items_json LONGTEXT NOT NULL,
    synced_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_student_academic_exams_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生本人教务考试安排快照';

CREATE TABLE IF NOT EXISTS student_academic_grades (
    user_id BIGINT NOT NULL PRIMARY KEY,
    total_gp VARCHAR(32) NULL,
    total_credits VARCHAR(32) NULL,
    semesters_json LONGTEXT NOT NULL,
    synced_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_student_academic_grades_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生本人教务成绩单快照';
