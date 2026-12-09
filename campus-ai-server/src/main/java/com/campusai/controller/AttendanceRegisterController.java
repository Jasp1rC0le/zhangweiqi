package com.campusai.controller;
import com.campusai.teaching.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;import java.io.IOException;
@RestController
@RequestMapping("/api/teaching/register")
public class AttendanceRegisterController {
 private final AttendanceRegisterService service;private final AttendanceRegisterWriter writer;private final ObjectMapper json;private final java.util.concurrent.Semaphore exports=new java.util.concurrent.Semaphore(1);
 public AttendanceRegisterController(AttendanceRegisterService service,AttendanceRegisterWriter writer,ObjectMapper json){this.service=service;this.writer=writer;this.json=json;}
 private <T>ResponseEntity<T>ok(T data){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);}
 @GetMapping("/options")public ResponseEntity<AttendanceRegisterService.Catalog> options(@RequestAttribute("currentUserId")long user,@RequestParam String view){return ok(service.catalog(user,view));}
 @GetMapping("/absence-warnings")public ResponseEntity<AttendanceRegisterService.AbsenceWarnings> absenceWarnings(@RequestAttribute("currentUserId")long user,@RequestParam String semester){return ok(service.absenceWarnings(user,semester));}
 @GetMapping("/absence-warnings/{courseId}/records")
 public ResponseEntity<AttendanceRegisterService.AbsenceRecords> warningRecords(@RequestAttribute("currentUserId")long user,
         @PathVariable String courseId,@RequestParam String semester,@RequestParam(defaultValue="0")int page){
  return ok(service.ownWarningRecords(user,semester,courseId,page));
 }
 public record AbsenceQuery(AttendanceRegisterService.AbsenceFilter filter,AttendanceRegisterService.AbsenceCriteria criteria,Integer page){}
 public record AbsenceDetail(AttendanceRegisterService.AbsenceFilter filter,String studentId,Integer page){}
 @PostMapping("/absences")
 public ResponseEntity<AttendanceRegisterService.AbsenceReport> absences(@RequestAttribute("currentUserId")long user,HttpServletRequest request)throws IOException{
  var input=TeachingController.bounded(json,request,AbsenceQuery.class);
  return ok(service.absences(user,input.filter(),input.criteria(),Objects.requireNonNullElse(input.page(),0)));
 }
 @PostMapping("/absences/records")
 public ResponseEntity<AttendanceRegisterService.AbsenceRecords> absenceRecords(@RequestAttribute("currentUserId")long user,HttpServletRequest request)throws IOException{
  var input=TeachingController.bounded(json,request,AbsenceDetail.class);
  return ok(service.absenceRecords(user,input.filter(),input.studentId(),Objects.requireNonNullElse(input.page(),0)));
 }
 @PostMapping("/page")public ResponseEntity<Map<String,Object>> page(@RequestAttribute("currentUserId")long user,HttpServletRequest request)throws IOException{var input=TeachingController.bounded(json,request,Page.class);return ok(service.page(user,input.filter(),input.page()));}
 public record Page(AttendanceRegisterService.Filter filter,int page){}
 @PostMapping("/lessons")public ResponseEntity<List<Map<String,Object>>> lessons(@RequestAttribute("currentUserId")long user,HttpServletRequest request)throws IOException{return ok(service.lessons(user,TeachingController.bounded(json,request,AttendanceRegisterService.Filter.class)));}
 @PostMapping("/export")public ResponseEntity<byte[]> export(@RequestAttribute("currentUserId")long user,HttpServletRequest request)throws IOException{
  if(!exports.tryAcquire())throw new org.springframework.web.server.ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"正在生成另一份点名册，请稍后再导出");
  try{var filter=TeachingController.bounded(json,request,AttendanceRegisterService.Filter.class);var data=service.snapshot(user,filter);var bytes=writer.write(data);var refreshed=service.snapshot(user,filter);
  if(!data.rows().equals(refreshed.rows())||!data.filter().equals(refreshed.filter()))throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"导出期间考勤或权限已变化，请重新导出");
  String name="考勤点名册_"+data.filter().from()+"_"+data.filter().to()+".xlsx";
  return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(AttendanceRegisterWriter.MIME)).header("Content-Disposition",ContentDisposition.attachment().filename(name,java.nio.charset.StandardCharsets.UTF_8).build().toString()).body(bytes);
  }finally{exports.release();}
 }
}
