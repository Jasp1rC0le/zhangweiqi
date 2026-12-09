-- Add the request type without altering any existing attendance or decision.
SET @campthink_leave_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='teaching_attendance_requests' AND column_name='request_kind');
SET @campthink_leave_ddl = IF(@campthink_leave_exists=0, 'ALTER TABLE teaching_attendance_requests ADD COLUMN request_kind VARCHAR(16) NOT NULL DEFAULT ''CORRECTION''', 'SELECT 1');
PREPARE campthink_leave_statement FROM @campthink_leave_ddl;
EXECUTE campthink_leave_statement;
DEALLOCATE PREPARE campthink_leave_statement;
