package com.campusai.security;

import com.campusai.exception.UnauthorizedException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CheckInBrowserCredentialsTest {
    private final CheckInDevice device = new CheckInDevice("isolated test marker signing key", true);
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final AuthSessionService sessions = mock(AuthSessionService.class);
    private static final String BY_KEY = "SELECT browser_id FROM teaching_check_in_browser_keys WHERE key_digest=?";

    @Test void expiredLoginCannotWriteABrowserKeyOrIssueVerification() throws Exception {
        var browser = credentials();
        String ended = "ended-test-session";
        var proof = proof(browser.challenge(10, ended), keyPair());
        doThrow(new UnauthorizedException("登录会话已失效，请重新登录"))
                .when(sessions).requireActiveForWrite(ended, 10);

        assertThrows(UnauthorizedException.class, () -> browser.confirm(10, ended, null, null, proof));
        verifyNoInteractions(db);
    }

    @Test
    void deviceReadinessIdentifiesTheRegisteredKeyFromItsBrowserMarker() throws Exception {
        var browser = credentials();
        String ticket = value(device.issueCookieIfNeeded(null, "student-session"));
        byte[] fingerprint = MessageDigest.getInstance("SHA-256").digest(keyPair().getPublic().getEncoded());
        String lookup = "SELECT key_digest FROM teaching_check_in_browser_keys WHERE browser_id=?";
        when(db.queryForList(lookup, byte[].class, device.id(ticket)))
                .thenReturn(List.of()).thenReturn(List.of(fingerprint));

        assertNull(browser.registeredKeyDigest(null));
        assertNull(browser.registeredKeyDigest(ticket));
        assertEquals(encode(fingerprint), browser.registeredKeyDigest(ticket));
    }

    @Test
    void registeredMarkerRequiresProofForTheCurrentSession() throws Exception {
        var browser = credentials();
        String session = "student-session";
        String ticket = value(device.issueCookieIfNeeded(null, session));
        String browserId = device.id(ticket);
        when(db.queryForList(eq(BY_KEY), eq(String.class), any(byte[].class))).thenReturn(List.of(browserId));

        assertNull(browser.signingContext(10, session, ticket, null));
        var keys = keyPair();
        var verified = browser.confirm(10, session, ticket, null, proof(browser.challenge(10, session), keys));
        assertNull(verified.cookie());
        assertTrue(verified.refresh());
        assertTrue(verified.sessionCookie().startsWith("campus_check_in_proof="));
        assertTrue(verified.sessionCookie().contains("Path=/api/teaching/check-in/student"));
        assertTrue(verified.sessionCookie().contains("HttpOnly"));
        assertTrue(verified.sessionCookie().contains("Secure"));
        assertTrue(verified.sessionCookie().contains("SameSite=Strict"));
        String proofCookie = value(verified.sessionCookie());
        assertNotNull(browser.signingContext(10, session, ticket, proofCookie));
        assertEquals(device.requireDigest(ticket), verified.confirmedBrowser().deviceDigest());
        assertEquals(encode(MessageDigest.getInstance("SHA-256").digest(keys.getPublic().getEncoded())),
                verified.confirmedBrowser().keyDigest());
        assertEquals(browser.signingContext(10, session, ticket, proofCookie), verified.confirmedBrowser().signingContext());
        assertNull(browser.signingContext(10, "new-login-session", ticket, proofCookie));
        assertNull(browser.signingContext(11, session, ticket, proofCookie));
    }

    @Test
    void aBrowserBoundToAnotherStudentCannotEnrollOrReceiveSessionProof() throws Exception {
        var browser = credentials();
        String session = "different-student-session";
        String ticket = value(device.issueCookieIfNeeded(null, session));
        when(db.queryForObject(startsWith("SELECT EXISTS"), eq(Boolean.class),
                eq(device.requireDigest(ticket)), eq(11L))).thenReturn(true);

        var result = browser.confirm(11, session, ticket, null, proof(browser.challenge(11, session), keyPair()));

        assertNull(result.cookie());
        assertNull(result.sessionCookie());
        assertNull(result.confirmedBrowser());
        assertFalse(result.refresh());
        verify(db, never()).update(any(String.class), any(Object[].class));
    }

    @Test
    void restoringAnotherStudentsBrowserReturnsOnlyTheExistingMarker() throws Exception {
        var browser = credentials();
        String session = "returning-browser";
        String retainedMarker = device.browserIdForSession("original-browser");
        when(db.queryForList(eq(BY_KEY), eq(String.class), any(byte[].class))).thenReturn(List.of(retainedMarker));
        when(db.queryForObject(startsWith("SELECT EXISTS"), eq(Boolean.class),
                eq(device.digestForId(retainedMarker)), eq(11L))).thenReturn(true);

        var result = browser.confirm(11, session, null, null, proof(browser.challenge(11, session), keyPair()));

        assertEquals(retainedMarker, device.id(value(result.cookie())));
        assertNull(result.sessionCookie());
        assertNull(result.confirmedBrowser());
        assertTrue(result.refresh());
        verify(db, never()).update(any(String.class), any(Object[].class));
    }

    @Test
    void creatingOrReplacingABrowserCookieStillRequiresAnAuthoritativeRead() throws Exception {
        var browser = credentials();
        String session = "fresh-session";
        String originalId = device.browserIdForSession("original-browser");
        when(db.queryForList(eq(BY_KEY), eq(String.class), any(byte[].class))).thenReturn(List.of(originalId));
        var keys = keyPair();
        for (String ticket : java.util.Arrays.asList(null, value(device.issueCookieIfNeeded(null, session)))) {
            var issued = browser.confirm(10, session, ticket, null, proof(browser.challenge(10, session), keys));
            assertNotNull(issued.cookie());
            assertNull(issued.confirmedBrowser());
            assertEquals(originalId, device.id(value(issued.cookie())));
        }
    }

    @Test
    void aRegisteredBrowserMarkerRemainsAuthoritativeWhenCredentialsDisagree() throws Exception {
        var browser = credentials();
        String session = "returning-student-session";
        String ticket = value(device.issueCookieIfNeeded(null, session));
        String marker = device.id(ticket);
        byte[] originalKey = MessageDigest.getInstance("SHA-256").digest(keyPair().getPublic().getEncoded());
        when(db.queryForList("SELECT key_digest FROM teaching_check_in_browser_keys WHERE browser_id=?",
                byte[].class, marker)).thenReturn(List.of(originalKey));
        when(db.queryForList(eq(BY_KEY), eq(String.class), any(byte[].class)))
                .thenReturn(List.of(device.browserIdForSession("different-registered-profile")));

        var conflict = assertThrows(ResponseStatusException.class, () ->
                browser.confirm(10, session, ticket, null, proof(browser.challenge(10, session), keyPair())));
        assertEquals(409, conflict.getStatusCode().value());
        assertEquals(encode(originalKey), browser.registeredKeyDigest(ticket));
        verify(db, never()).update(any(String.class), any(Object[].class));
    }

    @Test
    void aLegacyAttendanceMarkerCannotBeReplacedDuringRecovery() throws Exception {
        var browser = credentials();
        String session = "returning-legacy-student-session";
        String ticket = value(device.issueCookieIfNeeded(null, session));
        String initialDigest = device.requireDigest(ticket);
        when(db.queryForList(eq(BY_KEY), eq(String.class), any(byte[].class)))
                .thenReturn(List.of(device.browserIdForSession("different-registered-profile")));
        when(db.queryForList("""
                SELECT 1 FROM teaching_check_in_devices
                WHERE device_digest=?
                LIMIT 1
                """, Integer.class, initialDigest)).thenReturn(List.of(1));

        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
                browser.confirm(10, session, ticket, null, proof(browser.challenge(10, session), keyPair())))
                .getStatusCode().value());
        verify(db, never()).update(any(String.class), any(Object[].class));
    }

    @Test
    void legacyMarkerMustEnrollAndKeepsItsOriginalBinding() throws Exception {
        var browser = credentials();
        String session = "legacy-browser";
        String ticket = value(device.issueCookieIfNeeded(null, session));
        String browserId = device.id(ticket);
        when(db.queryForList(eq(BY_KEY), eq(String.class), any(byte[].class)))
                .thenReturn(List.of()).thenReturn(List.of(browserId));

        assertNull(browser.signingContext(10, session, ticket, null));
        var enrolled = browser.confirm(10, session, ticket, null, proof(browser.challenge(10, session), keyPair()));
        assertNull(enrolled.cookie());
        String proofCookie = value(enrolled.sessionCookie());
        assertNull(browser.signingContext(10, session, null, proofCookie));
        assertNotNull(browser.signingContext(10, session, ticket, proofCookie));
    }

    @Test
    void currentSessionAndEnrolledKeyMustAuthenticateTheExactCheckInAction() throws Exception {
        var browser = credentials();
        String session = "student-session";
        String ticket = value(device.issueCookieIfNeeded(null, session));
        var keys = keyPair();
        byte[] fingerprint = MessageDigest.getInstance("SHA-256").digest(keys.getPublic().getEncoded());
        when(db.queryForList(eq(BY_KEY), eq(String.class), eq(fingerprint))).thenReturn(List.of(device.id(ticket)));
        String proof = value(browser.confirm(10, session, ticket, null, proof(browser.challenge(10, session), keys)).sessionCookie());
        String context = browser.signingContext(10, session, ticket, proof);
        String lesson = "00000000-0000-4000-8000-000000000001";
        String prefix = "Campthink/check-in/action/v1\n" + context + "\nsubmit\n" + lesson + "\n";
        byte[] body = "{\"password\":\"004721\"}".getBytes(StandardCharsets.UTF_8);
        String key = encode(keys.getPublic().getEncoded());
        String signature = sign(keys, prefix, body);
        assertEquals(device.requireDigest(ticket),
                browser.requireSignedAction(10, session, ticket, proof, "submit", lesson, body, key, signature));
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
                browser.requireSignedAction(10, session, ticket, proof, "submit", lesson, body, null, null)).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class, () ->
                browser.requireSignedAction(10, session, ticket, proof, "qr-location", lesson, body, key, signature)).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class, () ->
                browser.requireSignedAction(10, session, ticket, proof, "submit", lesson, new byte[0], key, signature)).getStatusCode().value());
    }

    private CheckInBrowserCredentials credentials() throws Exception {
        var key = new JwtService(Base64.getEncoder().encodeToString(new byte[32]), 1000);
        return new CheckInBrowserCredentials(db, device, key, sessions);
    }

    private static KeyPair keyPair() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static CheckInBrowserCredentials.Proof proof(CheckInBrowserCredentials.Challenge challenge, KeyPair keys) throws Exception {
        return new CheckInBrowserCredentials.Proof(challenge.challenge(), encode(keys.getPublic().getEncoded()),
                sign(keys, challenge.challenge(), new byte[0]));
    }

    private static String sign(KeyPair keys, String prefix, byte[] body) throws Exception {
        var signer = Signature.getInstance("SHA256withECDSAinP1363Format");
        signer.initSign(keys.getPrivate());
        signer.update(prefix.getBytes(StandardCharsets.US_ASCII));
        signer.update(body);
        return encode(signer.sign());
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String value(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
    }
}
