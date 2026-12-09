package com.campusai.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class RegistrationUsernamePolicyTest {
    private CreateUserRequest registration(String username) {
        CreateUserRequest request = new CreateUserRequest();
        request.setUsername(username);
        request.setNickname("中文昵称");
        request.setPassword("synthetic-password");
        request.setSchoolId(1L);
        request.setPrivacyAccepted(true);
        request.setPolicyVersion("synthetic-test");
        return request;
    }

    @Test void acceptsAsciiUsernamesAndChineseNicknames() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            for (String name : new String[]{"abc", "001", "___", "Student_2026", "a".repeat(50)})
                assertThat(factory.getValidator().validate(registration(name))).isEmpty();
        }
    }

    @Test void rejectsUnicodeWhitespacePunctuationAndBoundaryViolations() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            for (String name : new String[]{"学生123", "Ａbc", "abc🙂", "ab c", "a-b", "a.b", "abc\n", "a\u200bb", "ab", "a".repeat(51), ""})
                assertThat(factory.getValidator().validate(registration(name)))
                    .anyMatch(error -> error.getPropertyPath().toString().equals("username"));
        }
    }

    @Test void existingUnicodeUsernameCanStillReachLogin() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            LoginRequest request = new LoginRequest();
            request.setUsername("已有中文账号");
            request.setPassword("synthetic-password");
            assertThat(factory.getValidator().validate(request)).isEmpty();
        }
    }
}
