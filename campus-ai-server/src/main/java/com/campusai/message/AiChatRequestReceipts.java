package com.campusai.message;

import com.campusai.dto.ChatReplyReceipt.State;
import com.campusai.dto.ChatResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;

@Repository
public class AiChatRequestReceipts {
    public record Entry(State state, Long userMessageId, Long assistantMessageId, String fingerprint,
                        boolean expired) {}

    public record Claim(boolean started, Entry entry) {}

    private final JdbcTemplate db;

    public AiChatRequestReceipts(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Claim claim(long userId, long conversationId, String requestId, String model, String question) {
        String fingerprint = fingerprint(model, question);
        Entry existing = findCurrent(userId, conversationId, requestId);
        if (existing == null) {
            try {
                int inserted = db.update("""
                        INSERT INTO ai_chat_request_receipts (conversation_id, request_id, fingerprint, state)
                        SELECT id, ?, ?, 'PROCESSING' FROM ai_conversations WHERE id = ? AND user_id = ?
                        """, requestId, fingerprint, conversationId, userId);
                return inserted == 1 ? new Claim(true, null) : null;
            } catch (DuplicateKeyException duplicate) {
                existing = findCurrent(userId, conversationId, requestId);
                if (existing == null) return null;
            }
        }
        if (!fingerprint.equals(existing.fingerprint())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请求编号已用于其他问题或模型");
        }
        return new Claim(false, existing);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Entry find(long userId, long conversationId, String requestId) {
        return findCurrent(userId, conversationId, requestId);
    }

    private Entry findCurrent(long userId, long conversationId, String requestId) {
        Entry entry = select(userId, conversationId, requestId);
        if (entry != null && entry.expired()) {
            // A dead worker cannot finish indefinitely. Allow a new attempt only after
            // this update has won against completion, or return the reply that won.
            fail(conversationId, requestId);
            return select(userId, conversationId, requestId);
        }
        return entry;
    }

    private Entry select(long userId, long conversationId, String requestId) {
        return db.query("""
                SELECT r.state, r.user_message_id, r.assistant_message_id, r.fingerprint,
                       r.state = 'PROCESSING' AND r.created_at <= CURRENT_TIMESTAMP - INTERVAL 5 MINUTE AS expired
                FROM ai_chat_request_receipts r
                JOIN ai_conversations c ON c.id = r.conversation_id
                WHERE c.user_id = ? AND r.conversation_id = ? AND r.request_id = ?
                """, (row, number) -> new Entry(State.valueOf(row.getString("state")),
                row.getObject("user_message_id", Long.class), row.getObject("assistant_message_id", Long.class),
                row.getString("fingerprint"), row.getBoolean("expired")), userId, conversationId, requestId)
                .stream().findFirst().orElse(null);
    }

    @Transactional
    public ChatResponse saveReply(long conversationId, String requestId, Supplier<ChatResponse> save) {
        if (requestId != null && db.queryForList(
                "SELECT id FROM ai_conversations WHERE id = ? FOR UPDATE", Long.class, conversationId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "对话不存在或无权访问");
        }
        ChatResponse reply = save.get();
        if (requestId != null && db.update("""
                UPDATE ai_chat_request_receipts
                SET state = 'COMPLETED', user_message_id = ?, assistant_message_id = ?
                WHERE conversation_id = ? AND request_id = ? AND state = 'PROCESSING'
                """, reply.getUserMessage().getId(), reply.getAssistantMessage().getId(), conversationId, requestId) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "本次回复已结束，请重新发送");
        }
        return reply;
    }

    public void fail(long conversationId, String requestId) {
        db.update("""
                UPDATE ai_chat_request_receipts SET state = 'FAILED'
                WHERE conversation_id = ? AND request_id = ? AND state = 'PROCESSING'
                """, conversationId, requestId);
    }

    private static String fingerprint(String model, String question) {
        try {
            byte[] input = (model + "\n" + question).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }
}
