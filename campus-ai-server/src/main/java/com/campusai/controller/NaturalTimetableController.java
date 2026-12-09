package com.campusai.controller;

import com.campusai.timetable.NaturalTimetableService;
import com.campusai.ai.client.ChatStreamingSupport;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api/timetable/unified")
public class NaturalTimetableController {
    private final NaturalTimetableService service;
    private final ChatStreamingSupport streams;
    public NaturalTimetableController(NaturalTimetableService service,ChatStreamingSupport streams){this.service=service;this.streams=streams;}
    @PostMapping("/ask")
    public ResponseEntity<NaturalTimetableService.Response> ask(@RequestAttribute("currentUserId") long user,@RequestBody NaturalTimetableService.Request request){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.ask(user,request));
    }
    @PostMapping(path="/ask/stream",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> stream(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session,@RequestAttribute("currentUserRole") String role,
            @RequestBody NaturalTimetableService.Request request, HttpServletResponse response) {
        return streams.streamResponse(response, user, session, role, delta -> service.ask(user, request, delta));
    }
}
