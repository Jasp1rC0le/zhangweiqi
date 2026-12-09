package com.campusai.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class CheckInDeviceTest {
    @Test void authenticatedDeviceCookieIsScopedAndStableAcrossSigningInstances() {
        var device = new CheckInDevice("isolated test signing material", true);
        String cookie = device.issueCookieIfNeeded(null, "first-session");
        assertTrue(cookie.startsWith("campus_check_in_device="));
        assertTrue(cookie.contains("Path=/api/teaching/check-in/student"));
        assertTrue(cookie.contains("Secure"));
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("SameSite=Strict"));
        String token = token(cookie);
        assertNull(device.issueCookieIfNeeded(token, "next-login-session"));
        var restarted = new CheckInDevice("isolated test signing material", true);
        assertEquals(device.requireDigest(token), restarted.requireDigest(token));
        assertEquals(device.requireDigest(token), restarted.digestIfPresent(token));
        assertNull(restarted.digestIfPresent("x" + token.substring(1) + "x"));
        assertNull(restarted.digestIfPresent(null));
        assertThrows(ResponseStatusException.class, () -> device.requireDigest("x" + token.substring(1) + "x"));
        assertThrows(ResponseStatusException.class, () -> device.requireDigest(null));
    }

    @Test void firstReadsInTheSameSessionIssueTheSameDevice() {
        var device = new CheckInDevice("isolated test signing material", true);
        var secondInstance = new CheckInDevice("isolated test signing material", true);
        String first = token(device.issueCookieIfNeeded(null, "same-login-session"));
        assertEquals(first, token(secondInstance.issueCookieIfNeeded(null, "same-login-session")));
        assertNotEquals(first, token(device.issueCookieIfNeeded(null, "other-login-session")));
        assertEquals(first, token(device.issueCookieIfNeeded("unrecognized-cookie", "same-login-session")));
        assertThrows(ResponseStatusException.class, () -> device.issueCookieIfNeeded(null, null));
    }

    @Test void pinnedDeviceKeyPreservesIssuedCookiesAndOwnershipAcrossLoginKeyRotation() throws Exception {
        String previousSecret = "synthetic previous login key";
        var legacy = new CheckInDevice(previousSecret, true);
        String existing = token(legacy.issueCookieIfNeeded(null, "student-session"));
        String ownerKey = legacy.requireDigest(existing);
        Mac derive = Mac.getInstance("HmacSHA256");
        derive.init(new SecretKeySpec(previousSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String pinned = HexFormat.of().formatHex(derive.doFinal(
                "campthink/student-check-in/device/v1".getBytes(StandardCharsets.US_ASCII)));

        var rotatedWithoutPin = new CheckInDevice("synthetic replacement login key", true);
        assertNull(rotatedWithoutPin.digestIfPresent(existing));
        var rotated = new CheckInDevice("synthetic replacement login key", true, pinned);
        assertEquals(ownerKey, rotated.requireDigest(existing));
        assertNull(rotated.issueCookieIfNeeded(existing, "new-student-session"));
        assertEquals(existing, token(rotated.issueCookieIfNeeded(null, "student-session")));
    }

    @Test void invalidConfiguredDeviceKeyFailsWithoutEchoingItsValue() {
        String invalid = "invalid-synthetic-key";
        var failure = assertThrows(IllegalArgumentException.class,
                () -> new CheckInDevice("synthetic login key", true, invalid));
        assertFalse(failure.getMessage().contains(invalid));
    }

    private static String token(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
    }
}
