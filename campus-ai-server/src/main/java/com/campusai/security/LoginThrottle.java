package com.campusai.security;

import com.campusai.exception.InvalidCredentialsException;
import com.campusai.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@Service
public class LoginThrottle {
    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);
    private static final Pattern MARKS = Pattern.compile("\\p{M}");
    private static final int ACCOUNT_FAILURE_ALERT = 20;
    private static final int LOGIN_SOURCE_LIMIT = 300;
    private final JdbcTemplate jdbc;
    private final Semaphore passwordChecks = new Semaphore(Math.max(2,
            Math.min(8, Runtime.getRuntime().availableProcessors())));

    public LoginThrottle(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record LoginSource(String key, LocalDateTime windowStart) {}

    public User withLoginSlot(Supplier<User> check) {
        if (!passwordChecks.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "登录请求较多，请稍后重试");
        }
        try {
            return check.get();
        } finally {
            passwordChecks.release();
        }
    }

    @Transactional(timeout = 5, noRollbackFor = ResponseStatusException.class)
    public LoginSource checkLoginSource(HttpServletRequest request) {
        // Only the address provided by the trusted server/proxy configuration is used.
        String key = chargeAttempt("ip:" + remote(request));
        return jdbc.query("""
                SELECT window_start FROM auth_login_attempts WHERE bucket_key=? AND attempts<=?
                """, (row, index) -> new LoginSource(key, row.getObject(1, LocalDateTime.class)), key, LOGIN_SOURCE_LIMIT)
                .stream().findFirst().orElseThrow(LoginThrottle::tooFrequent);
    }

    @Transactional(timeout = 5)
    public void creditFirstStudentLogin(LoginSource source, long studentAccountId) {
        // Bind a credit to the same window as the charge. The source row lock makes
        // the one-time credit and the counter update a single operation.
        if (jdbc.queryForList("""
                SELECT bucket_key FROM auth_login_attempts WHERE bucket_key=? AND window_start=? AND attempts>0 FOR UPDATE
                """, String.class, source.key(), source.windowStart()).isEmpty()) return;
        String creditKey = digest("login:student-success:" + source.key() + ":" + source.windowStart() + ":" + studentAccountId);
        if (jdbc.update("""
                INSERT IGNORE INTO auth_login_attempts (bucket_key, window_start, attempts) VALUES (?, ?, 1)
                """, creditKey, source.windowStart()) == 1) {
            jdbc.update("UPDATE auth_login_attempts SET attempts=attempts-1 WHERE bucket_key=?", source.key());
        }
    }

    public User verifyLogin(HttpServletRequest request, Long accountId, String identifier, Supplier<User> verifier) {
        String identity = accountId == null ? "input:" + normalized(identifier) : "account:" + accountId;
        String pair = "login:pair:" + remote(request) + ":" + identity;
        increment(pair, 10);
        User user;
        try {
            user = verifier.get();
        } catch (InvalidCredentialsException invalid) {
            // An aggregate provides a distributed-guessing signal without locking the target
            // account out from a healthy source. Rejected-at-admission requests do not run BCrypt.
            if (recordAttempt("login:failed:" + identity) >= ACCOUNT_FAILURE_ALERT
                    && claimFailureAlert(identity)) {
                log.warn("event=auth_login_failure_threshold failures={} windowMinutes=15", ACCOUNT_FAILURE_ALERT);
            }
            throw invalid;
        }
        jdbc.update("DELETE FROM auth_login_attempts WHERE bucket_key = ?", digest(pair));
        return user;
    }

    private boolean claimFailureAlert(String identity) {
        String key = digest("login:alert:" + identity);
        return jdbc.update("INSERT IGNORE INTO auth_login_attempts (bucket_key, window_start, attempts) "
                + "VALUES (?, NOW(), 1)", key) == 1
                || jdbc.update("UPDATE auth_login_attempts SET window_start = NOW() WHERE bucket_key = ? "
                + "AND window_start < NOW() - INTERVAL 15 MINUTE", key) == 1;
    }

    private String remote(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        return remote == null ? "unknown" : remote;
    }

    private String normalized(String identifier) {
        String decomposed = Normalizer.normalize(identifier.trim(), Normalizer.Form.NFKD);
        return MARKS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
    }

    public void checkRecovery(String identifier, HttpServletRequest request) {
        increment("recovery-ip:" + remote(request), 80);
        increment("recovery-account:" + identifier.trim().toLowerCase(Locale.ROOT), 5);
    }

    public void checkRecoveryPerSource(String identifier, HttpServletRequest request) {
        String normalized = identifier.trim().toLowerCase(Locale.ROOT);
        increment("recovery-ip:" + remote(request), 80);
        increment("recovery-pair:" + remote(request) + ":" + normalized, 5);
        increment("recovery-account-aggregate:" + normalized, 50);
    }

    public void checkAccountChange(String action,Long userId,HttpServletRequest request) {
        increment("account-change-ip:"+action+":"+remote(request),300);
        increment("account-change-user:"+action+":"+userId,5);
    }

    public void checkPublic(String action, int maximum, HttpServletRequest request) {
        increment("public:" + action + ":" + remote(request), maximum);
    }

    private void increment(String identifier, int maximum) {
        if (recordAttempt(identifier) > maximum) throw tooFrequent();
    }

    private static ResponseStatusException tooFrequent() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请15分钟后重试");
    }

    private String chargeAttempt(String identifier) {
        String key = digest(identifier);
        jdbc.update("INSERT INTO auth_login_attempts (bucket_key, window_start, attempts) "
                + "VALUES (?, NOW(), 1) ON DUPLICATE KEY UPDATE "
                + "attempts = IF(window_start < NOW() - INTERVAL 15 MINUTE, 1, attempts + 1), "
                + "window_start = IF(window_start < NOW() - INTERVAL 15 MINUTE, NOW(), window_start)", key);
        return key;
    }

    private int recordAttempt(String identifier) {
        String key = chargeAttempt(identifier);
        Integer attempts = jdbc.queryForObject(
                "SELECT attempts FROM auth_login_attempts WHERE bucket_key = ?", Integer.class, key);
        return attempts == null ? 0 : attempts;
    }

    private String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
}
