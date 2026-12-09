package com.campusai.controller;

import com.campusai.timetable.SchoolAcademicSyncService;
import com.campusai.security.AuthSessionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/timetable/courses/academic")
public class SchoolAcademicController {
    private final SchoolAcademicSyncService service;private final AuthSessionService sessions;
    public SchoolAcademicController(SchoolAcademicSyncService service,AuthSessionService sessions){this.service=service;this.sessions=sessions;}
    // No generated toString: credential-bearing requests must not become log records.
    public static class Credentials {
        @NotBlank @Size(max=100) private String username;
        @NotBlank @Size(max=128) private String password;
        @NotBlank @Pattern(regexp="2026-11-04") private String noticeVersion;
        public String getNoticeVersion(){return noticeVersion;}public void setNoticeVersion(String value){noticeVersion=value;}
        public String getUsername(){return username;}public void setUsername(String value){username=value;}
        public String getPassword(){return password;}public void setPassword(String value){password=value;}
    }
    public static final class SyncRequest extends Credentials {
        @Min(0) @Max(1000000) private int revision;
        @Pattern(regexp="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") private String requestId;
        public String getRequestId(){return requestId;}public void setRequestId(String value){requestId=value;}
        public int getRevision(){return revision;}public void setRevision(int value){revision=value;}
    }
    @PostMapping(value="/verify-identity", consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<java.util.Map<String,Boolean>> verifyIdentity(@RequestAttribute("currentUserId") long owner,
            @RequestAttribute("currentSessionId") String session, @RequestAttribute("currentUserRole") String role,
            @Valid @RequestBody Credentials request) {
        service.verifyIdentity(owner, request.getUsername(), request.getPassword(), () -> sessions.active(session,owner,role));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(java.util.Map.of("bound", true));
    }
    @PostMapping(value="/sync",consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<SchoolAcademicSyncService.Result> sync(@RequestAttribute("currentUserId")long owner,@RequestAttribute("currentSessionId")String session,@RequestAttribute("currentUserRole")String role,@Valid @RequestBody SyncRequest request){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(request.getRequestId()==null?service.sync(owner,request.getUsername(),request.getPassword(),request.getRevision(),()->sessions.active(session,owner,role)):service.sync(owner,request.getUsername(),request.getPassword(),request.getRevision(),request.getRequestId(),()->sessions.active(session,owner,role)));
    }
    @GetMapping("/requests/{requestId}") public ResponseEntity<SchoolAcademicSyncService.Status> status(@RequestAttribute("currentUserId")long owner,@RequestAttribute("currentSessionId")String session,@RequestAttribute("currentUserRole")String role,@PathVariable String requestId){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.status(owner,requestId,()->sessions.active(session,owner,role)));}
}
