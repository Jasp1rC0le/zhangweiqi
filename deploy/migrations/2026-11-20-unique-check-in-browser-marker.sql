SET @campthink_browser_index := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='teaching_check_in_browser_keys'
      AND index_name='uk_check_in_browser_id' AND non_unique=0
);
SET @campthink_browser_ddl := IF(@campthink_browser_index=0,
    'ALTER TABLE teaching_check_in_browser_keys ADD UNIQUE KEY uk_check_in_browser_id (browser_id)',
    'SELECT 1');
PREPARE campthink_browser_stmt FROM @campthink_browser_ddl;
EXECUTE campthink_browser_stmt;
DEALLOCATE PREPARE campthink_browser_stmt;
