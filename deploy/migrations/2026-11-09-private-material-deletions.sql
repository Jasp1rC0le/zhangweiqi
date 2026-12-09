CREATE TABLE IF NOT EXISTS private_material_deletions (
    id CHAR(36) PRIMARY KEY,
    next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_private_material_deletions_due(next_attempt_at,id)
);
