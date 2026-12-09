-- A null override means a full absence if the attendance status is ABSENT.
SET @ct_absence_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_attendance' AND COLUMN_NAME='absence_periods');
SET @ct_absence_ddl = IF(@ct_absence_exists=0, 'ALTER TABLE teaching_attendance ADD COLUMN absence_periods SMALLINT NULL, ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_absence_statement FROM @ct_absence_ddl;
EXECUTE ct_absence_statement;
DEALLOCATE PREPARE ct_absence_statement;
