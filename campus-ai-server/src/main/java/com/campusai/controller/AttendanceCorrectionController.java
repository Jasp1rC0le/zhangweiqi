package com.campusai.controller;

import com.campusai.teaching.AttendanceCorrectionService;
import com.campusai.teaching.TeachingService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.*;
import java.util.List;

@RestController
@RequestMapping("/api/teaching")
public class AttendanceCorrectionController {
    private final AttendanceCorrectionService corrections;
    private final TeachingService teaching;
    private final ObjectMapper json;
    public AttendanceCorrectionController(AttendanceCorrectionService corrections,TeachingService teaching,ObjectMapper json){this.corrections=corrections;this.teaching=teaching;this.json=json;}
    private <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @GetMapping("/lessons/{lesson}/corrections") public ResponseEntity<AttendanceCorrectionService.Page> page(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,@RequestParam String view,@RequestParam(defaultValue="ALL") String state,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return ok(corrections.page(user,lesson,view,state,page,size));}
    @GetMapping("/lessons/{lesson}/corrections/{id}") public ResponseEntity<AttendanceCorrectionService.Item> receipt(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,@PathVariable String id,@RequestParam String view){return ok(corrections.receipt(user,lesson,view,id));}
    @GetMapping("/lessons/{lesson}/corrections/{id}/review-preview") public ResponseEntity<AttendanceCorrectionService.ReviewPreview> reviewPreview(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,@PathVariable String id,@RequestParam String view){return ok(corrections.reviewPreview(user,lesson,view,id));}
    @PostMapping(value="/lessons/{lesson}/corrections",consumes="application/json") public ResponseEntity<AttendanceCorrectionService.Item> request(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,HttpServletRequest request)throws IOException{return ok(corrections.request(user,lesson,TeachingController.bounded(json,request,AttendanceCorrectionService.Request.class)));}
    @PostMapping(value="/lessons/{lesson}/corrections",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<AttendanceCorrectionService.Item> requestWithAttachments(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,
            @RequestParam String application,@RequestPart(required=false) List<MultipartFile> files) {
        return ok(corrections.request(user,lesson,TeachingController.leaveForm(json,application,AttendanceCorrectionService.Request.class),files));
    }
    @GetMapping("/lessons/{lesson}/corrections/{id}/attachments")
    public ResponseEntity<?> listAttachments(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,
            @PathVariable String id,@RequestParam String view) {
        return ok(corrections.listAttachments(user,lesson,view,id));
    }
    @GetMapping("/lessons/{lesson}/corrections/{id}/attachments/{fileId}")
    public ResponseEntity<byte[]> downloadAttachment(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,
            @PathVariable String id,@PathVariable String fileId,@RequestParam String view) {
        return TeachingController.leaveAttachment(corrections.downloadAttachment(user,lesson,view,id,fileId));
    }
    @PostMapping(value="/lessons/{lesson}/corrections/{id}/review",consumes="application/json") public ResponseEntity<AttendanceCorrectionService.Item> review(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,@PathVariable String id,HttpServletRequest request)throws IOException{return ok(corrections.review(user,lesson,id,TeachingController.bounded(json,request,AttendanceCorrectionService.Review.class)));}
    @PostMapping("/lessons/{lesson}/corrections/{id}/withdraw")
    public ResponseEntity<AttendanceCorrectionService.Item> withdraw(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,@PathVariable String id){
        return ok(corrections.withdraw(user,lesson,id));
    }
    @PostMapping(value="/lessons/{lesson}/corrections/{id}/appeal",consumes="application/json")
    public ResponseEntity<AttendanceCorrectionService.Item> convertToAppeal(@RequestAttribute("currentUserId") long user,
            @PathVariable String lesson,@PathVariable String id,HttpServletRequest request)throws IOException {
        return ok(corrections.convertToAppeal(user,lesson,id,TeachingController.bounded(json,request,AttendanceCorrectionService.ConvertToAppeal.class)));
    }
    @PostMapping(value="/lessons/{lesson}/corrections/{id}/cancel-leave",consumes="application/json")
    public ResponseEntity<AttendanceCorrectionService.Item> cancelLeave(@RequestAttribute("currentUserId") long user,@PathVariable String lesson,@PathVariable String id,HttpServletRequest request)throws IOException{
        return ok(corrections.cancelLeave(user,lesson,id,TeachingController.bounded(json,request,AttendanceCorrectionService.CancelLeave.class)));
    }
    @GetMapping("/requests")
    public ResponseEntity<AttendanceCorrectionService.InboxPage> inbox(@RequestAttribute("currentUserId") long user,@RequestParam String view,
            @RequestParam(defaultValue="ALL") String state,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="ALL") String leaveType,@RequestParam(defaultValue="ALL") String kind,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,@RequestParam(defaultValue="") String search){
        return ok(corrections.inbox(user,view,state,page,size,leaveType,kind,from,to,search));
    }
    @GetMapping("/attention") public ResponseEntity<TeachingService.AttentionPage> attention(@RequestAttribute("currentUserId") long user,@RequestParam String view,@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return ok(teaching.attention(user,view,from,to,page,size));}
}
