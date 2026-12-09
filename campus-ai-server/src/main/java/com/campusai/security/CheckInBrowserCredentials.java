package com.campusai.security;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Pattern;

/** Restores a site-issued browser marker using an origin-local signing key. */
@Service
public class CheckInBrowserCredentials {
    public static final String SESSION_COOKIE = "campus_check_in_proof";
    public static final String CHALLENGE_HEADER = "X-Campthink-Check-In-Challenge";
    public static final String ACTION_KEY_HEADER = "X-Campthink-Check-In-Key";
    public static final String ACTION_SIGNATURE_HEADER = "X-Campthink-Check-In-Signature";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final Pattern CHALLENGE = Pattern.compile("[0-9]{10}\\.[A-Za-z0-9_-]{43}\\.[A-Za-z0-9_-]{43}");
    private static final Pattern SESSION_PROOF = Pattern.compile("[0-9]{10}\\.[A-Za-z0-9_-]{43}");
    private static final Pattern ENCODED = Pattern.compile("[A-Za-z0-9_-]+");
    private static final int CHALLENGE_SECONDS = 60;
    private static final Duration SESSION_LIFETIME = Duration.ofHours(12);
    private final JdbcTemplate jdbc;
    private final CheckInDevice device;
    private final AuthSessionService sessions;
    private final SecretKeySpec challengeKey;
    private final SecretKeySpec sessionKey;
    private final SecretKeySpec actionKey;
    private final ECParameterSpec p256;
    private final SecureRandom random = new SecureRandom();

    public CheckInBrowserCredentials(JdbcTemplate jdbc, CheckInDevice device, JwtService jwt, AuthSessionService sessions)
            throws GeneralSecurityException {
        this.jdbc = jdbc;
        this.device = device;
        this.sessions = sessions;
        challengeKey = new SecretKeySpec(jwt.deriveKey("Campthink/check-in-browser/challenge/v1"), "HmacSHA256");
        sessionKey = new SecretKeySpec(jwt.deriveKey("Campthink/check-in-browser/session/v1"), "HmacSHA256");
        actionKey = new SecretKeySpec(jwt.deriveKey("Campthink/check-in-browser/action-context/v1"), "HmacSHA256");
        var params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        p256 = params.getParameterSpec(ECParameterSpec.class);
    }

    public record Challenge(String challenge) {}
    public record Proof(String challenge, String publicKey, String signature) {}
    public record ConfirmedBrowser(String deviceDigest, String keyDigest, String signingContext) {}
    public record Result(String cookie, String sessionCookie, boolean refresh, ConfirmedBrowser confirmedBrowser) {}

    public Challenge challenge(long user, String session) {
        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        String body = Instant.now().getEpochSecond() + "." + URL_ENCODER.encodeToString(nonce);
        return new Challenge(body + "." + URL_ENCODER.encodeToString(sign(challengeKey, user, session, body)));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result confirm(long user, String session, String ticket, String sessionProof, Proof proof) {
        if (proof == null) throw invalid();
        validateChallenge(user, session, proof.challenge());
        byte[] fingerprint = verify(proof.publicKey(), proof.signature(), new byte[0],
                proof.challenge().getBytes(StandardCharsets.US_ASCII));
        sessions.requireActiveForWrite(session, user);
        String current = device.id(ticket);
        String initial = current == null ? device.browserIdForSession(session) : current;
        String initialDigest = device.digestForId(initial);
        if (ownedByAnotherStudent(user, initialDigest)) return restoreMarkerOnly(current, initial);
        String bound = browserForKey(fingerprint);
        if (bound == null) {
            // A registered marker can only continue with its existing key. The unique
            // browser index also keeps two first registrations from racing each other.
            jdbc.update("""
                    INSERT INTO teaching_check_in_browser_keys (key_digest, browser_id)
                    VALUES (?, ?) ON DUPLICATE KEY UPDATE key_digest=key_digest
                    """, fingerprint, initial);
            bound = browserForKey(fingerprint);
            if (bound == null) throw bindingConflict();
        }
        // Recovery can replace a provisional marker. An enrolled marker or an
        // older marker that already recorded attendance must keep its identity.
        if (!bound.equals(initial) && (keyForBrowser(initial) != null || hasAttendanceBinding(initial))) {
            throw bindingConflict();
        }
        String digest = bound.equals(initial) ? initialDigest : device.digestForId(bound);
        if (!bound.equals(initial) && ownedByAnotherStudent(user, digest)) return restoreMarkerOnly(current, bound);
        boolean retainedBrowser = bound.equals(current);
        String browserCookie = retainedBrowser ? null : device.cookieFor(bound);
        String verifiedCookie = validSessionProof(user, session, bound, sessionProof)
                ? null : issueSessionProof(user, session, bound);
        // A replaced browser cookie must be observed on a subsequent request before returning its desk.
        var confirmed = retainedBrowser ? new ConfirmedBrowser(digest,
                URL_ENCODER.encodeToString(fingerprint), actionContext(user, session, bound)) : null;
        return new Result(browserCookie, verifiedCookie, browserCookie != null || verifiedCookie != null, confirmed);
    }

    private Result restoreMarkerOnly(String current, String bound) {
        String cookie = bound.equals(current) ? null : device.cookieFor(bound);
        return new Result(cookie, null, cookie != null, null);
    }

    public boolean ownedByAnotherStudent(long user, String digest) {
        return digest != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM teaching_check_in_devices d
                    WHERE d.device_digest=? AND NOT EXISTS (
                        SELECT 1 FROM users u JOIN teaching_students s ON s.school_id=u.school_id AND s.user_id=u.id
                        WHERE u.id=? AND d.school_id=s.school_id AND d.student_id=s.id
                    )
                )
                """, Boolean.class, digest, user));
    }

    private String browserForKey(byte[] fingerprint) {
        var matching = jdbc.queryForList("SELECT browser_id FROM teaching_check_in_browser_keys WHERE key_digest=?",
                String.class, fingerprint);
        return matching.isEmpty() ? null : matching.get(0);
    }

    public String registeredKeyDigest(String ticket) {
        String browserId = device.id(ticket);
        if (browserId == null) return null;
        byte[] fingerprint = keyForBrowser(browserId);
        return fingerprint == null ? null : URL_ENCODER.encodeToString(fingerprint);
    }

    private byte[] keyForBrowser(String browserId) {
        var matches = jdbc.queryForList("SELECT key_digest FROM teaching_check_in_browser_keys WHERE browser_id=?",
                byte[].class, browserId);
        return matches.isEmpty() ? null : matches.get(0);
    }

    private boolean hasAttendanceBinding(String browserId) {
        return !jdbc.queryForList("""
                SELECT 1 FROM teaching_check_in_devices
                WHERE device_digest=?
                LIMIT 1
                """, Integer.class, device.digestForId(browserId)).isEmpty();
    }

    public String signingContext(long user, String session, String ticket, String sessionProof) {
        String browser = device.id(ticket);
        return browser != null && validSessionProof(user, session, browser, sessionProof)
                ? actionContext(user, session, browser) : null;
    }

    public String requireSignedAction(long user, String session, String ticket, String sessionProof,
            String purpose, String lessonId, byte[] body, String publicKey, String signature) {
        String digest = device.requireDigest(ticket);
        String browser = device.id(ticket);
        if (!validSessionProof(user, session, browser, sessionProof) || publicKey == null || signature == null)
            throw renewalRequired();
        String prefix = "Campthink/check-in/action/v1\n" + actionContext(user, session, browser)
                + "\n" + purpose + "\n" + lessonId + "\n";
        byte[] fingerprint = verify(publicKey, signature, prefix.getBytes(StandardCharsets.US_ASCII), body);
        if (!browser.equals(browserForKey(fingerprint))) throw renewalRequired();
        return digest;
    }

    private String actionContext(long user, String session, String browserId) {
        return URL_ENCODER.encodeToString(sign(actionKey, user, session, browserId));
    }

    private String issueSessionProof(long user, String session, String browserId) {
        String deadline = Long.toString(Instant.now().plus(SESSION_LIFETIME).getEpochSecond());
        String signature = URL_ENCODER.encodeToString(sign(sessionKey, user, session, browserId + "\n" + deadline));
        return device.studentCookie(SESSION_COOKIE, deadline + "." + signature, SESSION_LIFETIME);
    }

    private boolean validSessionProof(long user, String session, String browserId, String proof) {
        if (proof == null || !SESSION_PROOF.matcher(proof).matches()) return false;
        String deadline = proof.substring(0, 10);
        if (Long.parseLong(deadline) <= Instant.now().getEpochSecond()) return false;
        byte[] expected = sign(sessionKey, user, session, browserId + "\n" + deadline);
        return MessageDigest.isEqual(expected, URL_DECODER.decode(proof.substring(11)));
    }

    private void validateChallenge(long user, String session, String challenge) {
        if (challenge == null || !CHALLENGE.matcher(challenge).matches()) throw invalid();
        long issuedAt = Long.parseLong(challenge.substring(0, 10));
        long now = Instant.now().getEpochSecond();
        if (issuedAt > now || now - issuedAt > CHALLENGE_SECONDS)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "设备核验已过期，请刷新");
        int split = challenge.lastIndexOf('.');
        byte[] expected = sign(challengeKey, user, session, challenge.substring(0, split));
        if (!MessageDigest.isEqual(expected, URL_DECODER.decode(challenge.substring(split + 1)))) throw invalid();
    }

    private byte[] verify(String publicKey, String signed, byte[] prefix, byte[] body) {
        try {
            byte[] encoded = decode(publicKey, 91);
            byte[] signature = decode(signed, 64);
            var key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(encoded));
            if (!(key instanceof ECPublicKey ec) || !p256.getCurve().equals(ec.getParams().getCurve())
                    || !p256.getGenerator().equals(ec.getParams().getGenerator())
                    || !p256.getOrder().equals(ec.getParams().getOrder())
                    || p256.getCofactor() != ec.getParams().getCofactor()) throw invalid();
            var verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
            verifier.initVerify(ec);
            verifier.update(prefix);
            verifier.update(body);
            if (!verifier.verify(signature)) throw invalid();
            return MessageDigest.getInstance("SHA-256").digest(ec.getEncoded());
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            throw invalid();
        }
    }

    private static byte[] decode(String value, int bytes) {
        if (value == null || value.length() != (bytes * 4 + 2) / 3 || !ENCODED.matcher(value).matches()) throw invalid();
        byte[] raw = URL_DECODER.decode(value);
        if (raw.length != bytes) throw invalid();
        return raw;
    }

    private byte[] sign(SecretKeySpec key, long user, String session, String value) {
        if (session == null || session.isBlank())
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal((user + "\n" + session + "\n" + value).getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Device challenge signer is unavailable", failure);
        }
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "设备核验未通过，请刷新");
    }

    private static ResponseStatusException renewalRequired() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "请刷新签到页完成设备核验");
    }

    private static ResponseStatusException bindingConflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "签到设备与原绑定不一致，请使用原浏览器或请老师点名");
    }
}
