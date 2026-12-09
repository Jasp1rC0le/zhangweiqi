-- Additive only. Do not reinterpret or clear any existing effective_at/expires_at.
-- A legacy expiry may be corrected only after an individual source review with an audit trail.
SET @ct_review_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='knowledge_documents' AND COLUMN_NAME='reviewed_at');
SET @ct_review_ddl = IF(@ct_review_exists=0, 'ALTER TABLE knowledge_documents ADD COLUMN reviewed_at DATETIME NULL COMMENT ''本站实际核读时间，非官方生效时间'', ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_review_statement FROM @ct_review_ddl;
EXECUTE ct_review_statement;
DEALLOCATE PREPARE ct_review_statement;

SET @ct_review_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='knowledge_documents' AND COLUMN_NAME='review_after');
SET @ct_review_ddl = IF(@ct_review_exists=0, 'ALTER TABLE knowledge_documents ADD COLUMN review_after DATETIME NULL COMMENT ''本站计划复核时间，非官方截止时间'', ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_review_statement FROM @ct_review_ddl;
EXECUTE ct_review_statement;
DEALLOCATE PREPARE ct_review_statement;

SET @ct_review_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='knowledge_documents' AND COLUMN_NAME='review_note');
SET @ct_review_ddl = IF(@ct_review_exists=0, 'ALTER TABLE knowledge_documents ADD COLUMN review_note VARCHAR(1000) NULL COMMENT ''本站核读依据'', ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_review_statement FROM @ct_review_ddl;
EXECUTE ct_review_statement;
DEALLOCATE PREPARE ct_review_statement;

SET @ct_review_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='knowledge_document_events' AND COLUMN_NAME='review_details');
SET @ct_review_ddl = IF(@ct_review_exists=0, 'ALTER TABLE knowledge_document_events ADD COLUMN review_details TEXT NULL COMMENT ''日期及复核元数据更正前后快照'', ALGORITHM=INSTANT', 'SELECT 1');
PREPARE ct_review_statement FROM @ct_review_ddl;
EXECUTE ct_review_statement;
DEALLOCATE PREPARE ct_review_statement;
