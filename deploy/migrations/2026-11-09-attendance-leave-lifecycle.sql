-- Link a cancellation to its exact approved leave. Existing requests keep their original data.
SET @ct_leave_parent_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='teaching_attendance_requests' AND column_name='parent_leave_id');
SET @ct_leave_parent_ddl = IF(@ct_leave_parent_exists=0, 'ALTER TABLE teaching_attendance_requests ADD COLUMN parent_leave_id VARCHAR(36) NULL', 'SELECT 1');
PREPARE ct_leave_parent_statement FROM @ct_leave_parent_ddl;
EXECUTE ct_leave_parent_statement;
DEALLOCATE PREPARE ct_leave_parent_statement;
