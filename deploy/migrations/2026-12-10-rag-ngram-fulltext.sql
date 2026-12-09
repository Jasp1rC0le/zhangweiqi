-- Upgrade knowledge_chunks fulltext index to MySQL ngram parser for Chinese CJK tokenization.
-- Idempotent migration safe to apply on production MySQL 8.x.

SET @has_ngram := (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knowledge_chunks'
      AND INDEX_NAME = 'ft_chunk_content'
      AND INDEX_TYPE = 'FULLTEXT'
);

-- Drop legacy non-ngram fulltext index if present, then recreate with ngram parser
SET @drop_sql := IF(@has_ngram > 0,
    'ALTER TABLE knowledge_chunks DROP INDEX ft_chunk_content',
    'SELECT 1');
PREPARE stmt_drop FROM @drop_sql;
EXECUTE stmt_drop;
DEALLOCATE PREPARE stmt_drop;

ALTER TABLE knowledge_chunks
    ADD FULLTEXT KEY ft_chunk_content (content) WITH PARSER ngram;
