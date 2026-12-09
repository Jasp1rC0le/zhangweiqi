package com.campusai.controller;

import com.campusai.security.LoginThrottle;
import com.campusai.security.UsernameChangeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/account/username")
public class UsernameChangeController {
    private final UsernameChangeService changes;
    private final LoginThrottle throttle;

    public UsernameChangeController(UsernameChangeService changes, LoginThrottle throttle) {
        this.changes = changes;
        this.throttle = throttle;
    }

    @GetMapping
    public ResponseEntity<UsernameChangeService.State> state(@RequestAttribute("currentUserId") long userId) {
        return response(changes.state(userId));
    }

    @PostMapping("/code")
    public ResponseEntity<UsernameChangeService.State> requestCode(@RequestAttribute("currentUserId") long userId,
            @RequestAttribute(value = "currentSessionId", required = false) String sessionId,
            @RequestAttribute(value = "currentUserRole", required = false) String role,
            @Valid @RequestBody CodeRequest input, HttpServletRequest request) {
        throttle.checkAccountChange("username-code", userId, request);
        return response(changes.requestCode(userId, sessionId, role, input.username()));
    }

    @PostMapping("/confirm")
    public ResponseEntity<UsernameChangeService.State> confirm(@RequestAttribute("currentUserId") long userId,
            @RequestAttribute(value = "currentSessionId", required = false) String sessionId,
            @RequestAttribute(value = "currentUserRole", required = false) String role,
            @Valid @RequestBody Confirmation input, HttpServletRequest request) {
        throttle.checkAccountChange("username-confirm", userId, request);
        return response(changes.confirm(userId, sessionId, role, input.code()));
    }

    private ResponseEntity<UsernameChangeService.State> response(UsernameChangeService.State state) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(state);
    }

    public record CodeRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,50}",
            message = "用户名须为 3–50 位字母、数字或下划线") String username) {}
    public record Confirmation(@NotBlank @Pattern(regexp = "[0-9]{6}", message = "请输入 6 位验证码") String code) {
        @Override public String toString() { return "UsernameChangeConfirmation"; }
    }
}
