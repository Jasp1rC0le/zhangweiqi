package com.campusai.controller;

import com.campusai.security.AuthSessionService;
import com.campusai.timetable.StudentAcademicRecordsService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/academic")
public class StudentAcademicRecordsController {
    private final StudentAcademicRecordsService service;
    private final AuthSessionService sessions;

    public StudentAcademicRecordsController(StudentAcademicRecordsService service, AuthSessionService sessions) {
        this.service = service;
        this.sessions = sessions;
    }

    public record SyncRequest(String username, String password) {}

    @GetMapping("/records")
    public ResponseEntity<StudentAcademicRecordsService.RecordsSnapshot> read(
            @RequestAttribute("currentUserId") Long userId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.read(userId));
    }

    @PostMapping("/sync")
    public ResponseEntity<StudentAcademicRecordsService.SyncResult> sync(
            @RequestAttribute("currentUserId") Long userId,
            @RequestAttribute("currentUserRole") String role,
            @RequestAttribute("currentSessionId") String sessionId,
            @RequestBody SyncRequest body
    ) {
        var result = service.sync(
                userId,
                body == null ? null : body.username(),
                body == null ? null : body.password(),
                () -> sessions.active(sessionId, userId, role)
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(result);
    }
}
