package com.campusai.security;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
public class PasswordResetDispatcher {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetDispatcher.class);
    private static final int CAPACITY = 33;
    private static final int NONCE_BYTES = 12;
    private final AccountRecoveryService recovery;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final SecretKeySpec encryptionKey;
    private final SecretKeySpec fingerprintKey;
    private final SecureRandom random = new SecureRandom();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "password-reset-mail");
        thread.setDaemon(true);
        return thread;
    });

    public PasswordResetDispatcher(AccountRecoveryService recovery, JdbcTemplate jdbc,
                                   PlatformTransactionManager manager, JwtService jwt) throws GeneralSecurityException {
        this.recovery = recovery;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.encryptionKey = new SecretKeySpec(jwt.deriveKey("Campthink/reset-queue/encryption/v1"), "AES");
        this.fingerprintKey = new SecretKeySpec(jwt.deriveKey("Campthink/reset-queue/fingerprint/v1"), "HmacSHA256");
    }

    @PostConstruct
    void start() {
        worker.scheduleWithFixedDelay(this::processDue, 1, 1, TimeUnit.SECONDS);
    }

    // This deployment has one application process. Serialize admissions for an exact
    // capacity bound, and never look up the account or wait for SMTP on the HTTP thread.
    public synchronized boolean request(String username, String email) {
        try {
            var now = Timestamp.from(Instant.now());
            int pending = jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_dispatch WHERE expires_at > ?",
                    Integer.class, now);
            if (pending >= CAPACITY) {
                log.warn("event=auth_password_reset_queue_full");
                return false;
            }
            byte[] content = encode(username, email);
            Mac fingerprint = Mac.getInstance("HmacSHA256");
            fingerprint.init(fingerprintKey);
            byte[] digest = fingerprint.doFinal(content);
            int duplicate = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM password_reset_dispatch WHERE fingerprint=? AND expires_at > ?
                    """, Integer.class, digest, now);
            if (duplicate == 0) {
                jdbc.update("""
                        INSERT INTO password_reset_dispatch (payload,fingerprint,available_at,expires_at)
                        VALUES (?,?,?,?)
                        """, seal(content), digest, now, Timestamp.from(now.toInstant().plusSeconds(600)));
            }
            return true;
        } catch (DataAccessException | GeneralSecurityException failure) {
            log.warn("event=auth_password_reset_queue_unavailable");
            return false;
        }
    }

    void processDue() {
        try {
            jdbc.update("DELETE FROM password_reset_dispatch WHERE expires_at <= CURRENT_TIMESTAMP(3)");
            for (int i = 0; i < CAPACITY; i++) {
                if (Thread.currentThread().isInterrupted() || !processNext()) break;
            }
        } catch (RuntimeException failure) {
            log.warn("event=auth_password_reset_queue_poll_failed");
        }
    }

    private boolean processNext() {
        List<Job> ready = jdbc.query("""
                SELECT id,payload FROM password_reset_dispatch
                WHERE available_at <= CURRENT_TIMESTAMP(3) AND expires_at > CURRENT_TIMESTAMP(3)
                ORDER BY available_at,id LIMIT 1
                """, (row, index) -> new Job(row.getLong("id"), row.getBytes("payload")));
        if (ready.isEmpty()) return false;
        Job job = ready.get(0);
        try {
            transaction.executeWithoutResult(status -> {
                // If SMTP fails or the process stops before commit, both the job and
                // the previous valid reset link are restored by the database rollback.
                if (jdbc.update("""
                        DELETE FROM password_reset_dispatch WHERE id=? AND available_at <= CURRENT_TIMESTAMP(3)
                          AND expires_at > CURRENT_TIMESTAMP(3)
                        """, job.id()) == 1) {
                    Identity identity = open(job.payload());
                    if (identity != null) recovery.requestPasswordReset(identity.username(), identity.email());
                }
            });
        } catch (RuntimeException failure) {
            jdbc.update("UPDATE password_reset_dispatch SET available_at=? WHERE id=?",
                    Timestamp.from(Instant.now().plusSeconds(30)), job.id());
            log.warn("event=auth_password_reset_dispatch_deferred");
        }
        return true;
    }

    private byte[] encode(String username, String email) {
        byte[] name = (username == null ? "" : username.trim()).getBytes(StandardCharsets.UTF_8);
        byte[] mailbox = email.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(Short.BYTES + name.length + mailbox.length)
                .putShort((short) name.length).put(name).put(mailbox).array();
    }

    private byte[] seal(byte[] content) throws GeneralSecurityException {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey, new GCMParameterSpec(128, nonce));
        byte[] ciphertext = cipher.doFinal(content);
        return ByteBuffer.allocate(nonce.length + ciphertext.length).put(nonce).put(ciphertext).array();
    }

    private Identity open(byte[] payload) {
        try {
            if (payload.length < NONCE_BYTES + 16 + Short.BYTES) throw new GeneralSecurityException("invalid payload");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(128, payload, 0, NONCE_BYTES));
            ByteBuffer content = ByteBuffer.wrap(cipher.doFinal(payload, NONCE_BYTES, payload.length - NONCE_BYTES));
            int nameLength = Short.toUnsignedInt(content.getShort());
            if (nameLength >= content.remaining()) throw new GeneralSecurityException("invalid identity");
            byte[] name = new byte[nameLength];
            content.get(name);
            return new Identity(new String(name, StandardCharsets.UTF_8), StandardCharsets.UTF_8.decode(content).toString());
        } catch (GeneralSecurityException invalid) {
            log.warn("event=auth_password_reset_invalid_queued_payload");
            return null;
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
        try {
            worker.awaitTermination(12, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private record Job(long id, byte[] payload) {}
    private record Identity(String username, String email) {}
}
