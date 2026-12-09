-- The marker is written only after attendance commits for the closed round have finished.
SET @ct_night_settlement_wait = @@SESSION.lock_wait_timeout;
SET SESSION lock_wait_timeout = 5;
SET @ct_night_settlement_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='teaching_night_roll_call_rounds' AND COLUMN_NAME='settled_at');
SET @ct_night_settlement_ddl = IF(@ct_night_settlement_exists=0,
    'ALTER TABLE teaching_night_roll_call_rounds ADD COLUMN settled_at DATETIME(6) NULL, ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_night_settlement_statement FROM @ct_night_settlement_ddl;
EXECUTE ct_night_settlement_statement;
DEALLOCATE PREPARE ct_night_settlement_statement;
SET SESSION lock_wait_timeout = @ct_night_settlement_wait;
