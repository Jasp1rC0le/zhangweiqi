package com.campusai.controller;

import com.campusai.security.CheckInBrowserCredentials;
import com.campusai.security.CheckInDevice;
import com.campusai.teaching.ClassCheckInService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/teaching/check-in/student/device")
public class CheckInBrowserController {
    private final ClassCheckInService checkIns;
    private final CheckInBrowserCredentials browser;
    private final ObjectMapper json;

    public CheckInBrowserController(ClassCheckInService checkIns, CheckInBrowserCredentials browser, ObjectMapper json) {
        this.checkIns = checkIns;
        this.browser = browser;
        this.json = json;
    }

    @GetMapping("/challenge")
    public ResponseEntity<CheckInBrowserCredentials.Challenge> challenge(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session) {
        checkIns.requireLinkedStudent(user);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(browser.challenge(user, session));
    }

    @PostMapping(consumes = "application/json")
    public ResponseEntity<Map<String, Object>> confirm(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session,
            @RequestParam(defaultValue = "false") boolean includeDesk,
            @CookieValue(value = CheckInDevice.COOKIE, required = false) String ticket,
            @CookieValue(value = CheckInBrowserCredentials.SESSION_COOKIE, required = false) String sessionProof,
            HttpServletRequest request)
            throws IOException {
        checkIns.requireLinkedStudent(user);
        var proof = TeachingController.bounded(json, request, CheckInBrowserCredentials.Proof.class);
        var result = browser.confirm(user, session, ticket, sessionProof, proof);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (result.cookie() != null) response.header(HttpHeaders.SET_COOKIE, result.cookie());
        if (result.sessionCookie() != null) response.header(HttpHeaders.SET_COOKIE, result.sessionCookie());
        var confirmed = result.confirmedBrowser();
        if (includeDesk && confirmed != null) {
            // Refresh the authorized roster and round after verification. The submission still checks both cookies.
            var desk = checkIns.student(user, confirmed.deviceDigest())
                    .withBrowserVerification(confirmed.signingContext(), confirmed.keyDigest());
            return response.body(Map.of("refresh", result.refresh(), "desk", desk));
        }
        return response.body(Map.of("refresh", result.refresh()));
    }
}
