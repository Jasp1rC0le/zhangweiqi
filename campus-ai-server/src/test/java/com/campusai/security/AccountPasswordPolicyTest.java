package com.campusai.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountPasswordPolicyTest {
    @Test
    void minimumCountsUnicodeCodePointsAndBcryptMaximumCountsBytes() {
        assertThatThrownBy(() -> AccountPasswordPolicy.validateNew("abc123"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("8个字符");
        assertThatThrownBy(() -> AccountPasswordPolicy.validateNew("🔑".repeat(7)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("8个字符");
        assertThatCode(() -> AccountPasswordPolicy.validateNew("🔑".repeat(8))).doesNotThrowAnyException();
        assertThatCode(() -> AccountPasswordPolicy.validateNew("密".repeat(24))).doesNotThrowAnyException();
        assertThatThrownBy(() -> AccountPasswordPolicy.validateNew("密".repeat(25)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("密码过长");
        assertThatThrownBy(() -> AccountPasswordPolicy.validateNew("abcdefg\uD800"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("无效字符");
    }
}
