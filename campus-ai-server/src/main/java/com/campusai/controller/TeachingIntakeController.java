package com.campusai.controller;
import com.campusai.teaching.TeachingIntakeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.*;
@RestController
public class TeachingIntakeController {
 private final TeachingIntakeService service;private final ObjectMapper json;
 public TeachingIntakeController(TeachingIntakeService service,ObjectMapper json){this.service=service;this.json=json;}
 private <T> ResponseEntity<T> response(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
 @GetMapping("/api/teaching/intake-status") public ResponseEntity<Map<String,Object>> status(@RequestAttribute("currentUserId") long actor){return response(service.status(actor));}
 @GetMapping("/api/admin/teaching/intake/candidates") public ResponseEntity<List<Map<String,Object>>> candidates(@RequestAttribute("currentUserId") long actor){return response(service.candidates(actor));}
 @GetMapping("/api/admin/teaching/intake/{id}/members") public ResponseEntity<List<Map<String,Object>>> members(@RequestAttribute("currentUserId") long actor,@PathVariable String id){return response(service.members(actor,id));}
 @PostMapping("/api/admin/teaching/intake") public ResponseEntity<Map<String,Object>> ingest(@RequestAttribute("currentUserId") long actor,HttpServletRequest request)throws IOException{return response(service.ingest(actor,TeachingController.bounded(json,request,TeachingIntakeService.Intake.class)));}
 @PostMapping("/api/admin/teaching/intake/{id}/publish") public ResponseEntity<Map<String,String>> publish(@RequestAttribute("currentUserId") long actor,@PathVariable String id,HttpServletRequest request)throws IOException{return response(Map.of("courseId",service.publish(actor,id,TeachingController.bounded(json,request,TeachingIntakeService.Approval.class))));}
}
