package com.campusai.controller;

import com.campusai.dto.LoginRequest;
import com.campusai.dto.LoginResponse;
import com.campusai.dto.UserResponse;
import com.campusai.exception.UnauthorizedException;
import com.campusai.exception.InvalidCredentialsException;
import com.campusai.teaching.TeachingActivationService;
import com.campusai.teaching.TeachingService;
import com.campusai.security.JwtService;
import com.campusai.security.AuthSessionService;
import com.campusai.security.AuthCookieFactory;
import com.campusai.security.LoginThrottle;
import com.campusai.security.AccountRecoveryService;
import com.campusai.security.PasswordResetDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import com.campusai.service.AuthService;
import com.campusai.service.UserService;
import com.campusai.user.entity.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserService userService;
    private final JwtService jwtService;
    private final AuthSessionService sessions;
    private final AuthCookieFactory cookies;
    private final LoginThrottle throttle;
    private final AccountRecoveryService recovery;
    private final PasswordResetDispatcher passwordResets;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private TeachingActivationService staffActivation;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private TeachingService teaching;

    public AuthController(
            AuthService authService,
            UserService userService,
            JwtService jwtService,
            AuthSessionService sessions,
            AuthCookieFactory cookies,
            LoginThrottle throttle,
            AccountRecoveryService recovery,
            PasswordResetDispatcher passwordResets) {

        this.authService = authService;
        this.userService = userService;
        this.jwtService = jwtService;
        this.sessions = sessions;
        this.cookies = cookies;
        this.throttle = throttle;
        this.recovery = recovery;
        this.passwordResets = passwordResets;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest) {

        User user;
        try {
            user = authService.login(request, servletRequest, false);
        } catch (InvalidCredentialsException invalid) {
            // A pending account never receives a business session from its temporary credential.
            if (staffActivation == null
                    || !(request.getIdentifierType() == null || "USERNAME".equals(request.getIdentifierType()))
                    || request.getPassword() == null || !request.getPassword().matches("[A-Za-z0-9_-]{43}")) throw invalid;
            throttle.checkRecoveryPerSource("staff-temporary:" + request.getUsername().trim(), servletRequest);
            try {
                var setup = staffActivation.temporaryLogin(request.getUsername().trim(), request.getPassword());
                return ResponseEntity.accepted()
                        .header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .header(HttpHeaders.SET_COOKIE, cookies.clear(false))
                        .body(setup);
            } catch (org.springframework.web.server.ResponseStatusException failure) {
                if (failure.getStatusCode().value() < 500 || failure.getStatusCode().value() == 503) throw invalid;
                throw failure;
            }
        }

        return issued(sessions.issue(user), teachingAccess(user));
    }

    @PostMapping("/refresh")
    public ResponseEntity<LoginResponse> refresh(
            @CookieValue(name = "campus_refresh", required = false) String refreshToken) {
        return issued(sessions.refresh(refreshToken, false), null);
    }

    @PostMapping("/password-reset/request")
    public ResponseEntity<Void> requestPasswordReset(@Valid @RequestBody PasswordResetRequest request,
            HttpServletRequest servletRequest) {
        throttle.checkRecovery("password-reset-email:" + request.email().trim(), servletRequest);
        if (!passwordResets.request(request.username(), request.email())) {
            return ResponseEntity.status(503).header(HttpHeaders.RETRY_AFTER, "30")
                    .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
        }
        return ResponseEntity.accepted().header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    @PostMapping("/password-reset/check")
    public ResponseEntity<Void> checkPasswordResetLink(@Valid @RequestBody VerifyTokenRequest request,
            HttpServletRequest servletRequest) {
        throttle.checkRecovery("password-reset-link:" + request.token(), servletRequest);
        recovery.checkPasswordResetLink(request.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody PasswordResetConfirm request,
            HttpServletRequest servletRequest) {
        throttle.checkRecovery(request.token(), servletRequest);
        recovery.resetPassword(request.token(), request.password());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/email/verify")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyTokenRequest request,
            HttpServletRequest servletRequest) {
        throttle.checkPublic("email-verify", 60, servletRequest);
        recovery.verifyEmail(request.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = "campus_refresh", required = false) String refreshToken,
            HttpServletRequest servletRequest) {
        sessions.revoke(refreshToken);
        sessions.revokeAccessToken(servletRequest.getHeader(HttpHeaders.AUTHORIZATION));
        return ResponseEntity.status(HttpStatus.NO_CONTENT)
                .header(HttpHeaders.SET_COOKIE, cookies.clear(false)).build();
    }

    private TeachingService.Access teachingAccess(User user) {
        if (teaching == null || "ADMIN".equals(user.getRole())) return null;
        try {
            return teaching.access(user.getId());
        } catch (RuntimeException unavailable) {
            // Teaching availability must not prevent a valid account from signing in.
            return null;
        }
    }

    private ResponseEntity<LoginResponse> issued(AuthSessionService.IssuedSession session, TeachingService.Access access) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.set(session.refreshToken(), false))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new LoginResponse(session.accessToken(), "Bearer",
                        jwtService.getExpirationSeconds(), UserResponse.from(session.user()), access));
    }

    @GetMapping("/me")
    public ResponseEntity<UserResponse> getCurrentUser(
            @RequestAttribute("currentUserId") Long currentUserId) {

        User user = userService.getById(currentUserId);

        if (user == null || user.getStatus() != 1) {
            throw new UnauthorizedException(
                    "当前登录用户不存在或已被禁用"
            );
        }

        return ResponseEntity.ok(UserResponse.from(user));
    }

    public record PasswordResetRequest(@Size(max = 50) String username,
            @NotBlank @Email @Size(max = 254) String email) {}
    public record PasswordResetConfirm(@NotBlank @Size(max = 128) String token,
            @NotBlank @Size(max = 72) String password) {}
    public record VerifyTokenRequest(@NotBlank @Size(max = 128) String token) {}
}
