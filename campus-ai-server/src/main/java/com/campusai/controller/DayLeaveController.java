package com.campusai.controller;

import com.campusai.teaching.DayLeaveService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/teaching/leave-applications")
public class DayLeaveController {
    private final DayLeaveService leaves;private final ObjectMapper json;
    public DayLeaveController(DayLeaveService leaves,ObjectMapper json){this.leaves=leaves;this.json=json;}
    private <T> ResponseEntity<T> ok(T result){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);}
    @GetMapping("/preview") public ResponseEntity<?> preview(@RequestAttribute("currentUserId") long user,@RequestParam LocalDate from,@RequestParam LocalDate to){return ok(leaves.preview(user,from,to));}
    @PostMapping(consumes="application/json") public ResponseEntity<?> submit(@RequestAttribute("currentUserId") long user,HttpServletRequest request)throws IOException{return ok(leaves.submit(user,TeachingController.bounded(json,request,DayLeaveService.Draft.class)));}
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> submitWithAttachments(@RequestAttribute("currentUserId") long user,
            @RequestParam String application,@RequestPart(required=false) List<MultipartFile> files) {
        return ok(leaves.submit(user,TeachingController.leaveForm(json,application,DayLeaveService.Draft.class),files));
    }
    @GetMapping public ResponseEntity<?> page(@RequestAttribute("currentUserId") long user,@RequestParam String view,@RequestParam(defaultValue="ALL") String state,@RequestParam(defaultValue="0") int page){return ok(leaves.page(user,view,state,page));}
    @GetMapping("/{id}") public ResponseEntity<?> receipt(@RequestAttribute("currentUserId") long user,@PathVariable String id,@RequestParam String view){return ok(leaves.receipt(user,view,id));}
    @GetMapping("/{id}/attachments")
    public ResponseEntity<?> listAttachments(@RequestAttribute("currentUserId") long user,@PathVariable String id,@RequestParam String view) {
        return ok(leaves.listAttachments(user,view,id));
    }
    @GetMapping("/{id}/attachments/{fileId}")
    public ResponseEntity<byte[]> downloadAttachment(@RequestAttribute("currentUserId") long user,@PathVariable String id,
            @PathVariable String fileId,@RequestParam String view) {
        return TeachingController.leaveAttachment(leaves.downloadAttachment(user,view,id,fileId));
    }
    @PostMapping(value="/{id}/review",consumes="application/json") public ResponseEntity<?> review(@RequestAttribute("currentUserId") long user,@PathVariable String id,HttpServletRequest request)throws IOException{return ok(leaves.review(user,id,TeachingController.bounded(json,request,DayLeaveService.Decision.class)));}
    @PostMapping("/{id}/withdraw") public ResponseEntity<?> withdraw(@RequestAttribute("currentUserId") long user,@PathVariable String id){return ok(leaves.withdraw(user,id));}
    @PostMapping(value="/{id}/cancel",consumes="application/json") public ResponseEntity<?> cancel(@RequestAttribute("currentUserId") long user,@PathVariable String id,HttpServletRequest request)throws IOException{return ok(leaves.cancel(user,id,TeachingController.bounded(json,request,DayLeaveService.Cancel.class)));}
}
