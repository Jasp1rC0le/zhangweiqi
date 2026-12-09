-- Additive only. Applied explicitly before the offline CLI; no document or account writes.
CREATE TABLE IF NOT EXISTS knowledge_maintenance_events (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    operation_id VARCHAR(100) NOT NULL,
    school_id BIGINT NOT NULL,
    operator_kind VARCHAR(30) NOT NULL,
    operator_ref VARCHAR(120) NOT NULL,
    authorization_ref VARCHAR(500) NOT NULL,
    manifest_sha256 CHAR(64) NOT NULL,
    before_state MEDIUMTEXT NOT NULL,
    after_state MEDIUMTEXT NOT NULL,
    receipt_details MEDIUMTEXT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_knowledge_maintenance_operation (operation_id),
    CONSTRAINT fk_knowledge_maintenance_school FOREIGN KEY (school_id) REFERENCES schools (id),
    CONSTRAINT chk_knowledge_maintenance_operator CHECK (operator_kind = 'SSH_OPERATOR')
) COMMENT='显式运维知识元数据纠正，独立于真人管理员审计';
