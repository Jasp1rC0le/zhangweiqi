package com.campusai.controller;

import com.campusai.security.AuthSessionService;
import com.campusai.timetable.EmptyClassroomService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/timetable/empty-rooms")
public class EmptyClassroomController {
    private final EmptyClassroomService service;
    private final AuthSessionService sessions;

    public EmptyClassroomController(EmptyClassroomService service, AuthSessionService sessions) {
        this.service = service;
        this.sessions = sessions;
    }

    public record SyncRequest(
            String username,
            String password,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            Integer startPeriod,
            Integer endPeriod,
            String building
    ) {}

    @GetMapping
    public ResponseEntity<EmptyClassroomService.EmptyRoomResult> query(
            @RequestAttribute("currentUserId") Long userId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Integer startPeriod,
            @RequestParam(required = false) Integer endPeriod,
            @RequestParam(required = false) String building
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.query(userId, date, startPeriod, endPeriod, building));
    }

    @PostMapping("/sync")
    public ResponseEntity<EmptyClassroomService.EmptyRoomResult> sync(
            @RequestAttribute("currentUserId") Long userId,
            @RequestAttribute("currentUserRole") String role,
            @RequestAttribute("currentSessionId") String sessionId,
            @RequestBody SyncRequest body
    ) {
        var result = service.syncFromAcademicPortal(
                userId,
                body == null ? null : body.username(),
                body == null ? null : body.password(),
                body == null ? null : body.date(),
                body == null ? null : body.startPeriod(),
                body == null ? null : body.endPeriod(),
                body == null ? null : body.building(),
                () -> sessions.active(sessionId, userId, role)
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(result);
    }
}
