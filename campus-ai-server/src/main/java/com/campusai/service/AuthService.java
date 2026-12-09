package com.campusai.service;

import com.campusai.dto.LoginRequest;
import com.campusai.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;

public interface AuthService {

    User login(LoginRequest request, HttpServletRequest source, boolean administrator);

    default User login(LoginRequest request) {
        return login(request, null, false);
    }
}
