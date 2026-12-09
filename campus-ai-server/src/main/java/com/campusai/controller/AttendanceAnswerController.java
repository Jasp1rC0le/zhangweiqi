package com.campusai.controller;
import com.campusai.teaching.AttendanceAnswerService;
import com.campusai.ai.client.ChatStreamingSupport;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
@RestController
@RequestMapping("/api/teaching/attendance/ask")
public class AttendanceAnswerController {
 private final AttendanceAnswerService service;private final ChatStreamingSupport streams;
 public AttendanceAnswerController(AttendanceAnswerService service,ChatStreamingSupport streams){this.service=service;this.streams=streams;}
 @PostMapping(path="/stream",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
 public ResponseEntity<StreamingResponseBody> stream(@RequestAttribute("currentUserId") long user,
        @RequestAttribute("currentSessionId") String session, @RequestAttribute("currentUserRole") String role,
        @RequestBody AttendanceAnswerService.Request request, HttpServletResponse response) {
  return streams.streamResponse(response, user, session, role, delta -> service.ask(user, request, delta));
 }
}
