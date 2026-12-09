package com.campusai.controller;
import com.campusai.teaching.TeachingAdminWorkbench;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.time.LocalDate;
@RestController
@RequestMapping("/api/admin/teaching/workbench")
public class TeachingAdminWorkbenchController {
 private final TeachingAdminWorkbench service;public TeachingAdminWorkbenchController(TeachingAdminWorkbench service){this.service=service;}
 private <T> ResponseEntity<T> response(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
 @GetMapping("/options") public ResponseEntity<Map<String,Object>> options(@RequestAttribute("currentUserId")long actor){return response(service.options(actor));}
 @GetMapping("/lessons") public ResponseEntity<List<Map<String,Object>>> lessons(@RequestAttribute("currentUserId")long actor,@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(required=false)Long teacherId,@RequestParam(required=false)String sourceTeacherId,@RequestParam(required=false)String studentId,@RequestParam(required=false)String classId){return response(service.lessons(actor,from,to,teacherId,sourceTeacherId,studentId,classId));}
 @GetMapping("/lessons/{id}") public ResponseEntity<Map<String,Object>> roster(@RequestAttribute("currentUserId")long actor,@PathVariable String id,@RequestParam(required=false)String studentId,@RequestParam(required=false)String classId,@RequestParam(defaultValue="0")int page){return response(service.roster(actor,id,studentId,classId,page));}
 @GetMapping("/statistics") public ResponseEntity<List<Map<String,Object>>> statistics(@RequestAttribute("currentUserId")long actor,@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(required=false)String classId){return response(service.statistics(actor,from,to,classId));}

 @GetMapping("/records") public ResponseEntity<Map<String,Object>> records(@RequestAttribute("currentUserId")long actor,@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(required=false)Long teacherId,@RequestParam(required=false)String sourceTeacherId,@RequestParam(required=false)String classId,@RequestParam(defaultValue="false")boolean delegated,@RequestParam(defaultValue="0")int page){return response(service.records(actor,from,to,teacherId,sourceTeacherId,classId,delegated,page));}
 @DeleteMapping("/records/{id}") public ResponseEntity<Map<String,Object>> deleteRecord(@RequestAttribute("currentUserId")long actor,@PathVariable String id){return response(service.deleteRecord(actor,id));}

}
