-- Retain the round's verification requirement. Older receipts stay unknown.
SET @ct_receipt_lock_wait = @@SESSION.lock_wait_timeout;
SET SESSION lock_wait_timeout = 5;
SET @ct_receipt_location_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_check_in_round_results' AND COLUMN_NAME='location_required');
SET @ct_receipt_location_ddl = IF(@ct_receipt_location_exists=0,
    'ALTER TABLE teaching_check_in_round_results ADD COLUMN location_required BOOLEAN NULL, ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_receipt_location_statement FROM @ct_receipt_location_ddl;
EXECUTE ct_receipt_location_statement;
DEALLOCATE PREPARE ct_receipt_location_statement;
SET SESSION lock_wait_timeout = @ct_receipt_lock_wait;
