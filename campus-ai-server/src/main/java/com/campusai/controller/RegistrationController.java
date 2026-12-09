package com.campusai.controller;

import com.campusai.dto.CreateUserRequest;
import com.campusai.security.LoginThrottle;
import com.campusai.service.AccountRegistrationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RegistrationController {
    private final AccountRegistrationService registrations;
    private final LoginThrottle throttle;

    public RegistrationController(AccountRegistrationService registrations, LoginThrottle throttle) {
        this.registrations = registrations;
        this.throttle = throttle;
    }

    @PostMapping("/api/users/registration")
    public ResponseEntity<AccountRegistrationService.Result> register(@Valid @RequestBody Request request,
            HttpServletRequest servletRequest) {
        var academic = request.academic();
        throttle.checkRecoveryPerSource("register-academic:" + academic.username().strip(), servletRequest);
        var result = registrations.register(request.account(), academic.username(), academic.password(), request.recoveryEmail());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result);
    }

    public record Request(@Valid @NotNull CreateUserRequest account,
                          @Valid @NotNull(message = "请填写学号和教务系统密码") AcademicCredentials academic,
                          @Email(message = "请输入有效的邮箱地址") @Size(max = 254) String recoveryEmail) {
        @Override public String toString() { return "RegistrationRequest"; }
    }
    public record AcademicCredentials(@NotBlank(message = "请填写学号") @Size(max = 100) String username,
                                      @NotBlank(message = "请填写教务系统密码") @Size(max = 128) String password) {
        @Override public String toString() { return "AcademicCredentials"; }
    }
}
