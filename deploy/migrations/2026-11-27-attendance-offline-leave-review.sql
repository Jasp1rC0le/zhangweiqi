-- A value is present only on a teacher-recorded offline leave that can be reviewed.
SET @ct_offline_leave_lock_wait = @@SESSION.lock_wait_timeout;
SET SESSION lock_wait_timeout = 5;
SET @ct_offline_leave_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_attendance' AND COLUMN_NAME='offline_leave_state');
SET @ct_offline_leave_ddl = IF(@ct_offline_leave_exists=0,
    'ALTER TABLE teaching_attendance ADD COLUMN offline_leave_state VARCHAR(10) NULL, ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_offline_leave_stmt FROM @ct_offline_leave_ddl;
EXECUTE ct_offline_leave_stmt;
DEALLOCATE PREPARE ct_offline_leave_stmt;
SET SESSION lock_wait_timeout = @ct_offline_leave_lock_wait;
