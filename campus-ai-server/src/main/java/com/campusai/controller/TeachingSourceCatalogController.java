package com.campusai.controller;
import com.campusai.teaching.TeachingSourceCatalog;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import java.util.Map;
@RestController
@RequestMapping("/api/admin/teaching/catalog")
public class TeachingSourceCatalogController {
 private final TeachingSourceCatalog service;public TeachingSourceCatalogController(TeachingSourceCatalog service){this.service=service;}
 private <T> ResponseEntity<T> response(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
 @PostMapping("/reconcile") public ResponseEntity<Map<String,Object>> reconcile(@RequestAttribute("currentUserId")long actor){return response(service.reconcile(actor));}
 @GetMapping("/summary") public ResponseEntity<Map<String,Object>> summary(@RequestAttribute("currentUserId")long actor){return response(service.summary(actor));}
 @GetMapping public ResponseEntity<Map<String,Object>> list(@RequestAttribute("currentUserId")long actor,@RequestParam(required=false)String classId,@RequestParam(defaultValue="")String search,@RequestParam(defaultValue="0")int page){return response(service.list(actor,classId,search,page));}
 @GetMapping("/{id}") public ResponseEntity<Map<String,Object>> detail(@RequestAttribute("currentUserId")long actor,@PathVariable String id,@RequestParam(required=false)String classId,@RequestParam(defaultValue="0")int page){return response(service.detail(actor,id,classId,page));}
}
