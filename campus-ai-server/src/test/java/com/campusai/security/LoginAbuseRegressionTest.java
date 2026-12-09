package com.campusai.security;

import com.campusai.dto.LoginRequest;
import com.campusai.exception.InvalidCredentialsException;
import com.campusai.mapper.UserMapper;
import com.campusai.service.impl.AuthServiceImpl;
import com.campusai.teaching.AcademicLoginResolver;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LoginAbuseRegressionTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UserMapper users = mock(UserMapper.class);
    private final AcademicLoginResolver academic = mock(AcademicLoginResolver.class);
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(4);
    private final User admin = new User();
    private final Map<String, Integer> counters = new HashMap<>();
    private final AuthServiceImpl service = new AuthServiceImpl(users, passwords, academic, new LoginThrottle(jdbc));

    @BeforeEach
    void setup() {
        admin.setId(9L);
        admin.setRole("ADMIN");
        admin.setStatus(1);
        admin.setPasswordHash(passwords.encode("legacy"));
        when(users.findByUsername(anyString())).thenReturn(admin);
        when(users.findById(9L)).thenReturn(admin);
        when(academic.resolve("EMP-9", "EMPLOYEE")).thenReturn(9L);
        when(academic.resolve("STU-9", "STUDENT")).thenReturn(9L);
        when(jdbc.update(startsWith("INSERT INTO auth_login_attempts"), anyString()))
                .thenAnswer(call -> counters.merge(call.getArgument(1), 1, Integer::sum));
        when(jdbc.queryForObject(anyString(), eq(Integer.class), anyString()))
                .thenAnswer(call -> counters.get(call.getArgument(2)));
        when(jdbc.query(startsWith("SELECT window_start"), org.mockito.ArgumentMatchers.<RowMapper<LoginThrottle.LoginSource>>any(),
                        anyString(), eq(300)))
                .thenAnswer(call -> {
                    String key = call.getArgument(2);
                    return counters.getOrDefault(key, 0) <= 300
                            ? List.of(new LoginThrottle.LoginSource(key, LocalDateTime.of(2026, 11, 22, 8, 0))) : List.of();
                });
        when(jdbc.update(startsWith("DELETE FROM auth_login_attempts"), anyString()))
                .thenAnswer(call -> counters.remove(call.getArgument(1)) == null ? 0 : 1);
    }

    @Test
    void aliasesAndBothLoginEntrypointsShareOneSourceBucketWhileOtherSourcesCanLogIn() {
        MockHttpServletRequest attacker = source("192.0.2.10");
        for (int index = 0; index < 8; index++) {
            var alias = request("café" + "\u0301".repeat(index), "USERNAME", "wrong-credential");
            boolean administrator = index % 2 == 0;
            assertThatThrownBy(() -> service.login(alias, attacker, administrator))
                    .isInstanceOf(InvalidCredentialsException.class);
        }
        assertThatThrownBy(() -> service.login(request("EMP-9", "EMPLOYEE", "wrong-credential"), attacker, false))
                .isInstanceOf(InvalidCredentialsException.class);
        assertThatThrownBy(() -> service.login(request("STU-9", "STUDENT", "wrong-credential"), attacker, true))
                .isInstanceOf(InvalidCredentialsException.class);
        var correct = request("cafe", "USERNAME", "legacy");
        attacker.addHeader("X-Forwarded-For", "192.0.2.20");
        assertThatThrownBy(() -> service.login(correct, attacker, true))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure ->
                        assertThat(failure.getStatusCode().value()).isEqualTo(429));
        assertThat(service.login(correct, source("192.0.2.20"), true)).isSameAs(admin);
        assertThatThrownBy(() -> service.login(correct, attacker, false))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure ->
                        assertThat(failure.getStatusCode().value()).isEqualTo(429));
    }

    @Test
    void distributedFailuresRaiseOneSignalWithoutAnAccountWideLock() {
        when(jdbc.update(startsWith("INSERT IGNORE"), anyString()))
                .thenAnswer(call -> counters.putIfAbsent(call.getArgument(1), 1) == null ? 1 : 0);
        var wrong = request("cafe", "USERNAME", "wrong-credential");
        for (int index = 0; index < 21; index++) {
            var origin = source("192.0.2." + (100 + index));
            assertThatThrownBy(() -> service.login(wrong, origin, false))
                    .isInstanceOf(InvalidCredentialsException.class);
        }
        assertThat(counters.values()).contains(21);
        verify(jdbc, times(2)).update(startsWith("INSERT IGNORE"), anyString());
        assertThat(service.login(request("cafe", "USERNAME", "legacy"), source("192.0.2.42"), true))
                .isSameAs(admin);
    }

    @Test
    void longUtf8PasswordsReturnTheSameCredentialErrorForKnownAndUnknownNames() {
        when(users.findByUsername("missing")).thenReturn(null);
        for (String name : new String[]{"cafe", "missing"}) {
            var attempt = request(name, "USERNAME", "密".repeat(25));
            assertThatThrownBy(() -> service.login(attempt, source("192.0.2.40"), false))
                    .isInstanceOf(InvalidCredentialsException.class).hasMessage("用户名或密码错误");
        }
    }

    private MockHttpServletRequest source(String address) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(address);
        return request;
    }

    private LoginRequest request(String name, String type, String password) {
        LoginRequest request = new LoginRequest();
        request.setUsername(name);
        request.setIdentifierType(type);
        request.setPassword(password);
        return request;
    }
}
