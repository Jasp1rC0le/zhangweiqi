-- Additive. Existing staff grants and roll-call rounds do not require a backfill.
CREATE TABLE IF NOT EXISTS teaching_night_roll_call_responsibilities (
    id VARCHAR(36) PRIMARY KEY,
    school_id BIGINT NOT NULL,
    class_id VARCHAR(36) NOT NULL,
    student_id VARCHAR(36) NOT NULL,
    applicant_id BIGINT NOT NULL,
    status ENUM('PENDING','APPROVED','REJECTED','REVOKED') NOT NULL,
    note VARCHAR(200) NOT NULL DEFAULT '',
    requested_at DATETIME(6) NOT NULL,
    reviewed_by BIGINT NULL,
    reviewed_at DATETIME(6) NULL,
    revoked_by BIGINT NULL,
    revoked_at DATETIME(6) NULL,
    approved_slot TINYINT GENERATED ALWAYS AS (CASE WHEN status='APPROVED' THEN 1 END) VIRTUAL,
    pending_slot TINYINT GENERATED ALWAYS AS (CASE WHEN status='PENDING' THEN 1 END) VIRTUAL,
    UNIQUE KEY night_responsibility_active (school_id, class_id, approved_slot),
    UNIQUE KEY night_responsibility_pending (school_id, class_id, student_id, applicant_id, pending_slot),
    KEY night_responsibility_status (school_id, class_id, status, requested_at),
    KEY night_responsibility_student (school_id, class_id, student_id, applicant_id, requested_at),
    FOREIGN KEY (class_id) REFERENCES teaching_classes(id) ON DELETE CASCADE,
    FOREIGN KEY (student_id) REFERENCES teaching_students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
