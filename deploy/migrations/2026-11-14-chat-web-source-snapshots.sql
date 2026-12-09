-- A nullable snapshot can be added before the new app starts. Existing answers remain readable.
SET SESSION lock_wait_timeout = 5;
SET @ct_web_sources_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
           AND table_name = 'ai_messages' AND column_name = 'web_sources_json'),
    'SELECT 1',
    'ALTER TABLE ai_messages ADD COLUMN web_sources_json MEDIUMTEXT NULL COMMENT ''网页来源标题、链接与发布日期的快照'', ALGORITHM=INSTANT'
);
PREPARE ct_web_sources_statement FROM @ct_web_sources_ddl;
EXECUTE ct_web_sources_statement;
DEALLOCATE PREPARE ct_web_sources_statement;
