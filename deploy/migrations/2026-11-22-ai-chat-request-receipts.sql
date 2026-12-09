CREATE TABLE IF NOT EXISTS ai_chat_request_receipts (
    conversation_id BIGINT NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    state VARCHAR(16) NOT NULL,
    user_message_id BIGINT NULL,
    assistant_message_id BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conversation_id, request_id),
    CONSTRAINT fk_chat_receipt_conversation FOREIGN KEY (conversation_id)
        REFERENCES ai_conversations (id) ON DELETE CASCADE,
    CONSTRAINT chk_chat_receipt_state CHECK (
        (state = 'COMPLETED' AND user_message_id IS NOT NULL AND assistant_message_id IS NOT NULL)
        OR (state IN ('PROCESSING', 'FAILED') AND user_message_id IS NULL AND assistant_message_id IS NULL)
    )
) ENGINE=InnoDB;
