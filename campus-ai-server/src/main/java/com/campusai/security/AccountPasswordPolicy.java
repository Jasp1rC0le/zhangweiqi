package com.campusai.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;

public final class AccountPasswordPolicy {
    private AccountPasswordPolicy() {}

    public static void validateNew(String password) {
        if (password == null || password.isBlank() || password.codePointCount(0, password.length()) < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码至少需要8个字符");
        }
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(password)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码含无效字符，请重新输入");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码过长，请缩短后重试");
        }
    }
}
