-- Preserve historical browser ownership and select one active browser per student.
CREATE TABLE IF NOT EXISTS teaching_check_in_active_devices (
    school_id BIGINT NOT NULL,
    student_id VARCHAR(36) NOT NULL,
    device_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    verified_by BIGINT NULL,
    verified_at TIMESTAMP(6) NOT NULL,
    verified_user_id BIGINT NULL,
    PRIMARY KEY (school_id, student_id),
    UNIQUE KEY uq_active_check_in_browser (school_id, device_digest),
    CONSTRAINT fk_active_check_in_browser FOREIGN KEY (school_id, device_digest)
        REFERENCES teaching_check_in_devices(school_id,device_digest) ON DELETE CASCADE,
    CONSTRAINT fk_active_check_in_verified_user FOREIGN KEY (verified_user_id)
        REFERENCES users(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Zero marks only rows from the older schema. NULL is a retired authorization and
-- must never be reactivated by replaying this migration.
SET @ct_device_account_ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
      AND table_name='teaching_check_in_active_devices' AND column_name='verified_user_id'
), 'SELECT 1', 'ALTER TABLE teaching_check_in_active_devices ADD COLUMN verified_user_id BIGINT NULL DEFAULT 0');
PREPARE ct_device_account_stmt FROM @ct_device_account_ddl;
EXECUTE ct_device_account_stmt;
DEALLOCATE PREPARE ct_device_account_stmt;

UPDATE teaching_check_in_active_devices a
 LEFT JOIN teaching_students s ON s.school_id=a.school_id AND s.id=a.student_id
 LEFT JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id AND u.status=1
 SET a.verified_user_id=CASE WHEN EXISTS(
    SELECT 1 FROM teaching_binding_audit e WHERE e.school_id=a.school_id AND e.student_id=a.student_id
      AND a.verified_at<DATE_ADD(e.recorded_at, INTERVAL 1 SECOND)
 ) THEN NULL ELSE u.id END
 WHERE a.verified_user_id=0;

SET @ct_device_account_ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
      AND table_name='teaching_check_in_active_devices' AND column_name='verified_user_id' AND column_default='0'
), 'ALTER TABLE teaching_check_in_active_devices ALTER COLUMN verified_user_id DROP DEFAULT', 'SELECT 1');
PREPARE ct_device_account_stmt FROM @ct_device_account_ddl;
EXECUTE ct_device_account_stmt;
DEALLOCATE PREPARE ct_device_account_stmt;

SET @ct_device_account_ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE()
      AND table_name='teaching_check_in_active_devices' AND constraint_name='fk_active_check_in_verified_user'
), 'SELECT 1', 'ALTER TABLE teaching_check_in_active_devices ADD CONSTRAINT fk_active_check_in_verified_user FOREIGN KEY (verified_user_id) REFERENCES users(id) ON DELETE SET NULL');
PREPARE ct_device_account_stmt FROM @ct_device_account_ddl;
EXECUTE ct_device_account_stmt;
DEALLOCATE PREPARE ct_device_account_stmt;

INSERT INTO teaching_check_in_active_devices(school_id,student_id,device_digest,verified_at,verified_user_id)
 SELECT ranked.school_id,ranked.student_id,ranked.device_digest,ranked.bound_at,u.id
 FROM (
    SELECT d.*, ROW_NUMBER() OVER (
        PARTITION BY d.school_id,d.student_id ORDER BY d.bound_at DESC,d.device_digest
    ) AS position_in_history
    FROM teaching_check_in_devices d
 ) ranked
 JOIN teaching_students s ON s.school_id=ranked.school_id AND s.id=ranked.student_id
 JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id AND u.status=1
 LEFT JOIN teaching_check_in_active_devices current_device
   ON current_device.school_id=ranked.school_id AND current_device.student_id=ranked.student_id
 WHERE ranked.position_in_history=1 AND current_device.student_id IS NULL
   AND NOT EXISTS (
       SELECT 1 FROM teaching_binding_audit e WHERE e.school_id=ranked.school_id AND e.student_id=ranked.student_id
         AND e.recorded_at>=ranked.bound_at
   )
 ON DUPLICATE KEY UPDATE verified_at=teaching_check_in_active_devices.verified_at;

CREATE TABLE IF NOT EXISTS teaching_check_in_device_reviews (
    round_id VARCHAR(36) NOT NULL,
    student_id VARCHAR(36) NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    requester_id BIGINT NOT NULL,
    session_id VARCHAR(36) NOT NULL,
    device_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    review_code CHAR(6) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requested_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (round_id, student_id),
    UNIQUE KEY uq_check_in_review_id (request_id),
    UNIQUE KEY uq_check_in_review_browser (round_id,device_digest),
    CONSTRAINT fk_check_in_review_round FOREIGN KEY (round_id)
        REFERENCES teaching_check_in_rounds(round_id) ON DELETE CASCADE,
    CONSTRAINT fk_check_in_review_student FOREIGN KEY (student_id)
        REFERENCES teaching_students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
