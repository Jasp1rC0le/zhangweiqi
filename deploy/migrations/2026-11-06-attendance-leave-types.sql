-- Additive classification; historical leave remains unspecified, never inferred from free text.
SET @ct_leave_type_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_attendance_requests' AND COLUMN_NAME='leave_type');
SET @ct_leave_type_ddl = IF(@ct_leave_type_exists=0, 'ALTER TABLE teaching_attendance_requests ADD COLUMN leave_type VARCHAR(16) NOT NULL DEFAULT ''UNSPECIFIED''', 'SELECT 1');
PREPARE ct_leave_type_statement FROM @ct_leave_type_ddl;
EXECUTE ct_leave_type_statement;
DEALLOCATE PREPARE ct_leave_type_statement;
