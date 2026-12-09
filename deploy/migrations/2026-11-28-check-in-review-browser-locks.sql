-- Serialize classroom and night device review against the same browser key.
CREATE TABLE IF NOT EXISTS teaching_check_in_review_browser_locks (
    device_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    touched_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (device_digest),
    KEY ix_check_in_review_browser_touched (touched_at)
) ENGINE=InnoDB;
