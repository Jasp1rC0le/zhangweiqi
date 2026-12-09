-- NULL is an older result, empty means a staff write, and a UUID names the exact self check-in.
SET @ct_origin_lock_wait = @@SESSION.lock_wait_timeout;
SET SESSION lock_wait_timeout = 5;
SET @ct_origin_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_attendance' AND COLUMN_NAME='current_check_in_audit_id');
SET @ct_origin_ddl = IF(@ct_origin_exists=0,
    'ALTER TABLE teaching_attendance ADD COLUMN current_check_in_audit_id VARCHAR(36) NULL, ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_origin_statement FROM @ct_origin_ddl;
EXECUTE ct_origin_statement;
DEALLOCATE PREPARE ct_origin_statement;
SET SESSION lock_wait_timeout = @ct_origin_lock_wait;
