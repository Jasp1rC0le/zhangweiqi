package com.campusai.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Site-issued browser identifier used solely on student check-in endpoints. */
@Component
public class CheckInDevice {
    public static final String COOKIE = "campus_check_in_device";
    private static final Duration LIFETIME = Duration.ofDays(365);
    private static final Pattern SIGNED = Pattern.compile("[a-zA-Z0-9_-]{43}\\.[a-zA-Z0-9_-]{43}");
    private static final Pattern DEVICE_KEY = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private final byte[] key;
    private final boolean secure;

    @Autowired
    public CheckInDevice(@Value("${app.jwt.secret}") String secret,
                         @Value("${app.auth.secure-cookies:false}") boolean secure,
                         @Value("${app.teaching.check-in.device-key:}") String deviceKey) {
        if (!deviceKey.isEmpty() && !DEVICE_KEY.matcher(deviceKey).matches()) {
            throw new IllegalArgumentException("签到设备密钥必须为 64 位十六进制字符");
        }
        // An existing installation can pin its derived key before rotating its login key.
        key = deviceKey.isEmpty()
                ? sign(secret.getBytes(StandardCharsets.UTF_8), "campthink/student-check-in/device/v1")
                : HexFormat.of().parseHex(deviceKey);
        this.secure = secure;
    }

    CheckInDevice(String secret, boolean secure) {
        this(secret, secure, "");
    }

    public String issueCookieIfNeeded(String ticket, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录已失效，请重新登录");
        }
        if (id(ticket) != null) return null;
        // Initial reads in separate tabs can both arrive before either has set the cookie.
        return cookieFor(browserIdForSession(sessionId));
    }

    String browserIdForSession(String sessionId) {
        return ENCODER.encodeToString(sign(key, "issue:" + sessionId));
    }

    String cookieFor(String id) {
        String value = id + "." + ENCODER.encodeToString(sign(key, id));
        return studentCookie(COOKIE, value, LIFETIME);
    }

    String studentCookie(String name, String value, Duration lifetime) {
        return ResponseCookie.from(name, value).path("/api/teaching/check-in/student")
                .httpOnly(true).secure(secure).sameSite("Strict").maxAge(lifetime).build().toString();
    }

    public String requireDigest(String ticket) {
        String digest = digestIfPresent(ticket);
        if (digest == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "未识别到签到设备，请刷新签到页。若仍失败，请允许本站使用 Cookie");
        return digest;
    }

    public String digestIfPresent(String ticket) {
        String id = id(ticket);
        return id == null ? null : digestForId(id);
    }

    String digestForId(String id) {
        return HexFormat.of().formatHex(sign(key, "binding:" + id));
    }

    String id(String ticket) {
        if (ticket == null || !SIGNED.matcher(ticket).matches()) return null;
        String id = ticket.substring(0, 43);
        String signature = ENCODER.encodeToString(sign(key, id));
        return MessageDigest.isEqual(signature.getBytes(StandardCharsets.US_ASCII),
                ticket.substring(44).getBytes(StandardCharsets.US_ASCII)) ? id : null;
    }

    private static byte[] sign(byte[] secret, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Unable to initialize check-in signing", failure);
        }
    }
}
