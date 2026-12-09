CREATE TABLE IF NOT EXISTS teaching_check_in_browser_keys (
    key_digest BINARY(32) NOT NULL PRIMARY KEY,
    browser_id CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) COMMENT='签到浏览器的公钥摘要与站点发放标记';
