package com.campusai.controller;

import com.campusai.dto.UserResponse;
import com.campusai.service.UserService;
import com.campusai.user.entity.User;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/{id}")
    public ResponseEntity<UserResponse> getById(@PathVariable Long id,
            @RequestAttribute("currentUserId") Long currentUserId) {
        if (!id.equals(currentUserId)) return ResponseEntity.status(403).build();
        User user = userService.getById(id);

        if (user == null) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(UserResponse.from(user));
    }

    @PostMapping
    public void legacyRegistration() {
        throw new ResponseStatusException(HttpStatus.GONE, "请刷新页面，在学生注册入口完成教务核验");
    }
}
