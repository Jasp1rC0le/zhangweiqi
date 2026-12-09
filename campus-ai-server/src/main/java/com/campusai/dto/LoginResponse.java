package com.campusai.dto;

import com.campusai.teaching.TeachingService;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class LoginResponse {

    private String token;
    private String tokenType;
    private long expiresIn;
    private UserResponse user;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private TeachingService.Access teachingAccess;

    public LoginResponse(String token, String tokenType, long expiresIn, UserResponse user) {
        this(token, tokenType, expiresIn, user, null);
    }
}
