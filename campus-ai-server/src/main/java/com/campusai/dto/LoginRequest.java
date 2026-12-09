package com.campusai.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LoginRequest {

    @NotBlank(message = "用户名不能为空")
    @jakarta.validation.constraints.Size(max = 50)
    private String username;

    @jakarta.validation.constraints.Pattern(regexp = "USERNAME|EMPLOYEE|STUDENT|ACADEMIC")
    private String identifierType = "USERNAME";

    @NotBlank(message = "密码不能为空")
    @jakarta.validation.constraints.Size(max = 128)
    @lombok.ToString.Exclude
    private String password;

    @AssertTrue(message = "站点密码长度超限")
    public boolean isSitePasswordLengthValid() {
        return "ACADEMIC".equals(identifierType) || password == null || password.length() <= 72;
    }
}
