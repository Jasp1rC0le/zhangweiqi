-- A scoped receipt keeps the original confirmed preview and the actual committed revision.
SET @ct_preview_lock_wait = @@SESSION.lock_wait_timeout;
SET SESSION lock_wait_timeout = 5;
SET @ct_preview_revision = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_bulk_attendance_receipts' AND COLUMN_NAME='preview_revision');
SET @ct_preview_ddl = IF(@ct_preview_revision=0,
    'ALTER TABLE teaching_bulk_attendance_receipts ADD COLUMN preview_revision INT NULL, ALGORITHM=INSTANT',
    'SELECT 1');
PREPARE ct_preview_statement FROM @ct_preview_ddl;
EXECUTE ct_preview_statement;
DEALLOCATE PREPARE ct_preview_statement;
SET @ct_preview_fingerprint = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_bulk_attendance_receipts' AND COLUMN_NAME='scope_fingerprint');
SET @ct_preview_ddl = IF(@ct_preview_fingerprint=0,
    'ALTER TABLE teaching_bulk_attendance_receipts ADD COLUMN scope_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL, ALGORITHM=INSTANT',
    'SELECT 1');
PREPARE ct_preview_statement FROM @ct_preview_ddl;
EXECUTE ct_preview_statement;
DEALLOCATE PREPARE ct_preview_statement;
SET SESSION lock_wait_timeout = @ct_preview_lock_wait;
