CREATE TABLE IF NOT EXISTS account_username_changes (
    user_id BIGINT PRIMARY KEY,
    last_changed_at DATETIME NULL,
    pending_username VARCHAR(50) NULL,
    pending_email VARCHAR(254) NULL,
    code_hash BINARY(32) NULL,
    expires_at DATETIME NULL,
    CONSTRAINT fk_account_username_changes_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) COMMENT='用户名变更周期及一次性邮箱验证码';
