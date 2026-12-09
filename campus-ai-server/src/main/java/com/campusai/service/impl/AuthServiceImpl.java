package com.campusai.service.impl;

import com.campusai.dto.LoginRequest;
import com.campusai.exception.InvalidCredentialsException;
import com.campusai.mapper.UserMapper;
import com.campusai.security.LoginThrottle;
import com.campusai.service.AuthService;
import com.campusai.teaching.AcademicLoginResolver;
import com.campusai.timetable.SchoolAcademicSyncService;
import com.campusai.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class AuthServiceImpl implements AuthService {
    private final UserMapper users;
    private final PasswordEncoder passwords;
    private final AcademicLoginResolver academic;
    private final SchoolAcademicSyncService schoolCredentials;
    private final LoginThrottle throttle;
    private final String dummyHash;

    public AuthServiceImpl(UserMapper users, PasswordEncoder passwords) {
        this(users, passwords, null);
    }

    public AuthServiceImpl(UserMapper users, PasswordEncoder passwords, AcademicLoginResolver academic) {
        this(users, passwords, academic, null);
    }

    public AuthServiceImpl(UserMapper users, PasswordEncoder passwords, AcademicLoginResolver academic,
            LoginThrottle throttle) {
        this(users, passwords, academic, throttle, null);
    }

    @Autowired
    public AuthServiceImpl(UserMapper users, PasswordEncoder passwords, AcademicLoginResolver academic,
            LoginThrottle throttle, SchoolAcademicSyncService schoolCredentials) {
        this.users = users;
        this.passwords = passwords;
        this.academic = academic;
        this.schoolCredentials = schoolCredentials;
        this.throttle = throttle;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Override
    public User login(LoginRequest request, HttpServletRequest source, boolean administrator) {
        if (source == null || throttle == null) return authenticate(request, null, administrator);
        return authenticate(request, source, administrator);
    }

    private User authenticate(LoginRequest request, HttpServletRequest source, boolean administrator) {
        var admission = source != null ? throttle.checkLoginSource(source) : null;
        String identifier = request.getUsername().trim();
        boolean schoolLogin = !administrator && "ACADEMIC".equals(request.getIdentifierType());
        User account = resolve(identifier, request.getIdentifierType());
        Supplier<User> verifier = schoolLogin
                ? () -> verifyAcademic(identifier, request.getPassword(), account)
                : () -> (source != null && throttle != null)
                        ? throttle.withLoginSlot(() -> verify(request.getPassword(), account, administrator))
                        : verify(request.getPassword(), account, administrator);
        if (admission == null) return verifier.get();
        Long accountId = account == null ? null : account.getId();
        User verified = throttle.verifyLogin(source, accountId, identifier, verifier);
        if (!administrator && "STUDENT".equals(verified.getRole())) {
            throttle.creditFirstStudentLogin(admission, verified.getId());
        }
        return verified;
    }

    private User verifyAcademic(String studentNumber, String password, User account) {
        var invalid = new InvalidCredentialsException("学号或教务系统密码不匹配，请核对已关联的学籍");
        if (schoolCredentials == null || account == null || account.getSchoolId() == null
                || !Integer.valueOf(1).equals(account.getStatus())) throw invalid;
        try {
            if (schoolCredentials.verifyStudentLogin(account.getSchoolId(), studentNumber, password)) {
                User current = resolve(studentNumber, "ACADEMIC");
                if (current != null && account.getId().equals(current.getId())
                        && account.getSchoolId().equals(current.getSchoolId())
                        && Integer.valueOf(1).equals(current.getStatus())) return current;
            }
        } catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() != 422) throw failure;
        }
        throw invalid;
    }

    private User resolve(String identifier, String type) {
        if (type == null || "USERNAME".equals(type)) return users.findByUsername(identifier);
        Long id = academic == null ? null : academic.resolve(identifier, type);
        return id == null ? null : users.findById(id);
    }

    private User verify(String password, User account, boolean administrator) {
        boolean validLength = password != null && StandardCharsets.UTF_8.newEncoder().canEncode(password)
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
        boolean active = account != null && Integer.valueOf(1).equals(account.getStatus())
                && account.getPasswordHash() != null && !account.getPasswordHash().isBlank();
        String input = validLength ? password : "invalid-length";
        boolean matched = passwords.matches(input, active && validLength ? account.getPasswordHash() : dummyHash);
        if (!validLength || !active || !matched || administrator && !"ADMIN".equals(account.getRole())) {
            throw new InvalidCredentialsException(administrator ? "管理员账号或密码错误" : "用户名或密码错误");
        }
        return account;
    }
}
