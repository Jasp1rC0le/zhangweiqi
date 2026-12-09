SET @campthink_device_owner_index := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='teaching_check_in_devices'
      AND index_name='uq_check_in_device_owner' AND non_unique=0
);
SET @campthink_device_owner_ddl := IF(@campthink_device_owner_index=0,
    'ALTER TABLE teaching_check_in_devices ADD UNIQUE KEY uq_check_in_device_owner (device_digest)',
    'SELECT 1');
PREPARE campthink_device_owner_stmt FROM @campthink_device_owner_ddl;
EXECUTE campthink_device_owner_stmt;
DEALLOCATE PREPARE campthink_device_owner_stmt;

SET @campthink_class_review_index := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='teaching_check_in_device_reviews'
      AND index_name='ix_check_in_review_browser_recent'
);
SET @campthink_class_review_ddl := IF(@campthink_class_review_index=0,
    'ALTER TABLE teaching_check_in_device_reviews ADD INDEX ix_check_in_review_browser_recent (device_digest,requested_at)',
    'SELECT 1');
PREPARE campthink_class_review_stmt FROM @campthink_class_review_ddl;
EXECUTE campthink_class_review_stmt;
DEALLOCATE PREPARE campthink_class_review_stmt;

SET @campthink_night_review_index := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='teaching_night_roll_call_device_reviews'
      AND index_name='ix_night_review_browser_recent'
);
SET @campthink_night_review_ddl := IF(@campthink_night_review_index=0,
    'ALTER TABLE teaching_night_roll_call_device_reviews ADD INDEX ix_night_review_browser_recent (device_digest,requested_at)',
    'SELECT 1');
PREPARE campthink_night_review_stmt FROM @campthink_night_review_ddl;
EXECUTE campthink_night_review_stmt;
DEALLOCATE PREPARE campthink_night_review_stmt;
