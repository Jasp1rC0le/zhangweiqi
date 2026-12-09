CREATE TABLE IF NOT EXISTS password_reset_dispatch (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    payload VARBINARY(2048) NOT NULL,
    fingerprint BINARY(32) NOT NULL,
    available_at DATETIME(3) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    INDEX idx_password_reset_dispatch_due (available_at, id),
    INDEX idx_password_reset_dispatch_expiry (expires_at),
    INDEX idx_password_reset_dispatch_fingerprint (fingerprint)
) COMMENT='短期加密密码重置投递队列';
