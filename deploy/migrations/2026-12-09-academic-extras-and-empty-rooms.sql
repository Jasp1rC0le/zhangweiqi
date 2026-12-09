-- Additive migration: persist student academic extended info and school empty-room live occupancy cache.
CREATE TABLE IF NOT EXISTS student_academic_profile_extras (
    user_id BIGINT NOT NULL PRIMARY KEY,
    profile_json LONGTEXT NOT NULL,
    other_exams_json LONGTEXT NOT NULL,
    warnings_json LONGTEXT NOT NULL,
    textbooks_json LONGTEXT NOT NULL,
    unscheduled_json LONGTEXT NOT NULL,
    plan_json LONGTEXT NOT NULL,
    synced_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_student_academic_extras_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生本人教务拓展信息快照';

CREATE TABLE IF NOT EXISTS school_empty_room_snapshots (
    school_id BIGINT NOT NULL,
    target_date DATE NOT NULL,
    snapshot_json LONGTEXT NOT NULL,
    synced_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (school_id, target_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学校空教室实时占用快照缓存';
