package com.campusai.controller;
import com.campusai.teaching.TeachingActivationService;
import com.campusai.security.LoginThrottle;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
@RestController
public class TeachingActivationController {
 private final TeachingActivationService service;private final ObjectMapper json;private final LoginThrottle throttle;
 public TeachingActivationController(TeachingActivationService service,ObjectMapper json,LoginThrottle throttle){this.service=service;this.json=json;this.throttle=throttle;}
 public record Code(String code){}
 private <T> ResponseEntity<T> response(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
 @GetMapping("/api/admin/teaching/teacher-activation") public ResponseEntity<Map<String,Object>> accounts(@RequestAttribute("currentUserId")long actor,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="25")int size){return response(service.accounts(actor,page,size));}
 @PostMapping("/api/admin/teaching/teacher-activation/preview") public ResponseEntity<Map<String,Object>> preview(@RequestAttribute("currentUserId")long actor,HttpServletRequest request)throws IOException{return response(service.preview(actor,TeachingController.bounded(json,request,TeachingActivationService.Selection.class)));}
 @PostMapping("/api/admin/teaching/teacher-activation/provision") public ResponseEntity<Map<String,Object>> provision(@RequestAttribute("currentUserId")long actor,HttpServletRequest request)throws IOException{return response(service.provision(actor,TeachingController.bounded(json,request,TeachingActivationService.Provision.class)));}
 @PostMapping("/api/admin/teaching/teacher-activation/secretary/preview") public ResponseEntity<Map<String,Object>> previewSecretary(@RequestAttribute("currentUserId")long actor,HttpServletRequest request)throws IOException{return response(service.previewSecretary(actor,TeachingController.bounded(json,request,TeachingActivationService.SecretaryPlan.class)));}
 @PostMapping("/api/admin/teaching/teacher-activation/secretary/provision") public ResponseEntity<Map<String,Object>> provisionSecretary(@RequestAttribute("currentUserId")long actor,HttpServletRequest request)throws IOException{return response(service.provisionSecretary(actor,TeachingController.bounded(json,request,TeachingActivationService.SecretaryProvision.class)));}
 @GetMapping("/api/admin/teaching/teacher-activation/{user}") public ResponseEntity<Map<String,Object>> status(@RequestAttribute("currentUserId")long actor,@PathVariable long user){return response(service.status(actor,user));}
 @PostMapping("/api/admin/teaching/teacher-activation/{user}/issue") public ResponseEntity<Map<String,Object>> issue(@RequestAttribute("currentUserId")long actor,@PathVariable long user,HttpServletRequest request)throws IOException{return response(service.issue(actor,user,TeachingController.bounded(json,request,TeachingActivationService.Issue.class)));}
 @PostMapping("/api/admin/teaching/teacher-activation/{user}/revoke") public ResponseEntity<Map<String,Object>> revoke(@RequestAttribute("currentUserId")long actor,@PathVariable long user,HttpServletRequest request)throws IOException{return response(service.revoke(actor,user,TeachingController.bounded(json,request,TeachingActivationService.Revoke.class)));}
 @PostMapping("/api/auth/teacher-activation/preview") public ResponseEntity<Map<String,Object>> previewCode(HttpServletRequest request)throws IOException{var input=TeachingController.bounded(json,request,Code.class);limit(input.code,request);return response(service.previewCode(input.code));}
 @PostMapping("/api/auth/teacher-activation/activate") public ResponseEntity<Void> activate(HttpServletRequest request)throws IOException{var input=TeachingController.bounded(json,request,TeachingActivationService.Activation.class);limit(input.code(),request);service.activate(input);return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();}
 private void limit(String code,HttpServletRequest request){String digest;try{digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Objects.toString(code,"").getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}throttle.checkRecovery("teacher-activation:"+digest,request);}
}
