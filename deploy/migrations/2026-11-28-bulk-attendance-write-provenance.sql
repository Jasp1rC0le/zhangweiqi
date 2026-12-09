-- A batch token survives only as long as that exact attendance row is untouched.
SET @ct_bulk_lock_wait = @@SESSION.lock_wait_timeout;
SET SESSION lock_wait_timeout = 5;
SET @ct_bulk_row_token = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_attendance' AND COLUMN_NAME='bulk_write_token');
SET @ct_bulk_ddl = IF(@ct_bulk_row_token=0,
    'ALTER TABLE teaching_attendance ADD COLUMN bulk_write_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL, ALGORITHM=INSTANT',
    'SELECT 1');
PREPARE ct_bulk_statement FROM @ct_bulk_ddl;
EXECUTE ct_bulk_statement;
DEALLOCATE PREPARE ct_bulk_statement;

CREATE TRIGGER IF NOT EXISTS teaching_attendance_bulk_token_invalidation
BEFORE UPDATE ON teaching_attendance FOR EACH ROW
SET NEW.bulk_write_token=IF(NEW.bulk_write_token <=> OLD.bulk_write_token, NULL, NEW.bulk_write_token);

-- Enable token-based undo only after the invalidation trigger exists.
SET @ct_bulk_receipt_token = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_bulk_attendance_undo' AND COLUMN_NAME='write_token');
SET @ct_bulk_ddl = IF(@ct_bulk_receipt_token=0,
    'ALTER TABLE teaching_bulk_attendance_undo ADD COLUMN write_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL, ALGORITHM=INSTANT',
    'SELECT 1');
PREPARE ct_bulk_statement FROM @ct_bulk_ddl;
EXECUTE ct_bulk_statement;
DEALLOCATE PREPARE ct_bulk_statement;
SET SESSION lock_wait_timeout = @ct_bulk_lock_wait;
