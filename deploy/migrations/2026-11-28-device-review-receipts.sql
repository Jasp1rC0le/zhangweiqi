-- A receipt records one committed teacher action. It carries no verification code or device credential.
CREATE TABLE IF NOT EXISTS teaching_device_review_receipts (
    request_id VARCHAR(36) NOT NULL,
    school_id BIGINT NOT NULL,
    reviewer_id BIGINT NOT NULL,
    review_scope VARCHAR(10) NOT NULL,
    context_id VARCHAR(36) NOT NULL,
    round_id VARCHAR(36) NOT NULL,
    recorded_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (request_id),
    CONSTRAINT fk_device_review_receipt_school FOREIGN KEY (school_id) REFERENCES schools(id) ON DELETE CASCADE,
    CONSTRAINT fk_device_review_receipt_reviewer FOREIGN KEY (reviewer_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
