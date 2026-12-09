package com.campusai.controller;
import com.campusai.teaching.TeachingSelectionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.*;
@RestController
public class TeachingSelectionController {
 private final TeachingSelectionService service;private final ObjectMapper json;
 public TeachingSelectionController(TeachingSelectionService service,ObjectMapper json){this.service=service;this.json=json;}
 private <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
 @GetMapping("/api/teaching/selection") public ResponseEntity<Map<String,Object>> mine(@RequestAttribute("currentUserId") long actor){return ok(service.mine(actor));}
 @PostMapping("/api/teaching/selection/claim") public ResponseEntity<Map<String,Boolean>> claim(@RequestAttribute("currentUserId") long actor,HttpServletRequest req)throws IOException{service.claim(actor,TeachingController.bounded(json,req,TeachingSelectionService.Claim.class));return ok(Map.of("submitted",true));}
 @GetMapping("/api/admin/teaching/student-claims") public ResponseEntity<List<Map<String,Object>>> claims(@RequestAttribute("currentUserId") long actor){return ok(service.claims(actor));}
 @PostMapping("/api/admin/teaching/student-claims/{user}/review") public ResponseEntity<Map<String,Boolean>> review(@RequestAttribute("currentUserId") long actor,@PathVariable long user,HttpServletRequest req)throws IOException{service.review(actor,user,TeachingController.bounded(json,req,TeachingSelectionService.Review.class));return ok(Map.of("reviewed",true));}
 @PostMapping({"/api/teaching/selection/choice","/api/teaching/selection/change-requests",
     "/api/admin/teaching/intake/{candidate}/open-sport","/api/admin/teaching/intake/{candidate}/enroll-selected",
     "/api/admin/teaching/sport-changes/{id}/review"})
 public void retiredSportSelection(){
     throw new org.springframework.web.server.ResponseStatusException(HttpStatus.GONE,"体育安排以教务课表为准，请导入或刷新本人课表");
 }
}
