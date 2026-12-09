package com.campusai.controller;
import com.campusai.teaching.TeachingAdminCorrectionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Map;
@RestController
public class TeachingAdminCorrectionController {
 private final TeachingAdminCorrectionService service;private final ObjectMapper json;
 public TeachingAdminCorrectionController(TeachingAdminCorrectionService service,ObjectMapper json){this.service=service;this.json=json;}
 @GetMapping("/api/admin/teaching/lessons/{id}/correction") public ResponseEntity<Map<String,Object>> preview(@RequestAttribute("currentUserId")long actor,@PathVariable String id,@RequestParam String studentId){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.preview(actor,id,studentId));}
 @PostMapping("/api/admin/teaching/lessons/{id}/correction") public ResponseEntity<Void> correct(@RequestAttribute("currentUserId")long actor,@PathVariable String id,HttpServletRequest request)throws IOException{service.correct(actor,id,TeachingController.bounded(json,request,TeachingAdminCorrectionService.Correction.class));return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();}
}
