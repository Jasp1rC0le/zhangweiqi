package com.campusai.controller;

import com.campusai.teaching.ClassCheckInService;
import com.campusai.teaching.TeacherAttendanceWrite;
import com.campusai.security.CheckInDevice;
import com.campusai.teaching.CheckInDeviceReviews.ApprovalReceipt;
import com.campusai.security.CheckInBrowserCredentials;
import com.campusai.security.TeachingRequestGate;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/teaching/check-in")
public class ClassCheckInController {
    public static final String SUBMISSION_REQUEST = ClassCheckInController.class.getName() + ".submission";
    private final ClassCheckInService checkIns;
    private final CheckInDevice device;
    private final CheckInBrowserCredentials browser;
    private final ObjectMapper json;
    private final TeacherAttendanceWrite attendanceWrite;

    public ClassCheckInController(ClassCheckInService checkIns, CheckInDevice device,
                                  CheckInBrowserCredentials browser, ObjectMapper json,
                                  TeacherAttendanceWrite attendanceWrite) {
        this.checkIns = checkIns;
        this.device = device;
        this.browser = browser;
        this.json = json;
        this.attendanceWrite = attendanceWrite;
    }

    @GetMapping("/teacher/{lessonId}")
    public ResponseEntity<ClassCheckInService.TeacherView> teacher(@RequestAttribute("currentUserId") long user,
            @PathVariable String lessonId, @RequestParam(required = false) String roundId) {
        return privateResponse(checkIns.teacher(user, lessonId, roundId));
    }

    @GetMapping("/teacher/{lessonId}/status")
    public ResponseEntity<ClassCheckInService.TeacherStatus> teacherStatus(@RequestAttribute("currentUserId") long user,
                                                                          @PathVariable String lessonId) {
        return privateResponse(checkIns.teacherStatus(user, lessonId));
    }

    @GetMapping("/teacher/{lessonId}/progress")
    public ResponseEntity<ClassCheckInService.TeacherProgress> teacherProgress(@RequestAttribute("currentUserId") long user,
            @PathVariable String lessonId, @RequestParam(defaultValue = "false") boolean includePending) {
        return privateResponse(checkIns.teacherProgress(user, lessonId, includePending));
    }

    @GetMapping("/teacher/{lessonId}/device-reviews")
    public ResponseEntity<List<ClassCheckInService.DeviceReviewRow>> deviceReviews(
            @RequestAttribute("currentUserId") long user, @PathVariable String lessonId, @RequestParam String roundId) {
        return privateResponse(checkIns.pendingDevices(user, lessonId, roundId));
    }

    @PostMapping(value = "/teacher/{lessonId}/device-reviews/lookup", consumes = "application/json")
    public ResponseEntity<ClassCheckInService.DeviceReviewRow> findDeviceReview(@RequestAttribute("currentUserId") long user,
            @PathVariable String lessonId, HttpServletRequest request) throws IOException {
        var input = TeachingController.bounded(json, request, ClassCheckInService.DeviceReviewLookup.class);
        return privateResponse(checkIns.findPendingDevice(user, lessonId, input));
    }

    @PostMapping(value = "/teacher/{lessonId}/device-reviews/{requestId}", consumes = "application/json")
    public ResponseEntity<ClassCheckInService.Receipt> approveDevice(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session, @PathVariable String lessonId, @PathVariable String requestId,
            HttpServletRequest request) throws IOException {
        var decision = TeachingController.bounded(json, request, ClassCheckInService.DeviceReviewDecision.class);
        return privateResponse(attendanceWrite.execute(user, session, () -> checkIns.approveDevice(user, lessonId, requestId, decision)));
    }

    @GetMapping("/teacher/{lessonId}/device-reviews/{requestId}/receipt")
    public ResponseEntity<ApprovalReceipt> deviceApprovalReceipt(@RequestAttribute("currentUserId") long user,
            @PathVariable String lessonId, @PathVariable String requestId) {
        return privateResponse(checkIns.deviceApprovalReceipt(user, lessonId, requestId));
    }

    @PostMapping(value = "/teacher/{lessonId}", consumes = "application/json")
    public ResponseEntity<ClassCheckInService.TeacherView> start(@RequestAttribute("currentUserId") long user,
                                                               @RequestAttribute("currentSessionId") String session,
                                                               @PathVariable String lessonId,
                                                               HttpServletRequest request) throws IOException {
        var input = TeachingController.bounded(json, request, ClassCheckInService.Start.class);
        return privateResponse(attendanceWrite.execute(user, session, () -> checkIns.start(user, lessonId, input)));
    }

    @DeleteMapping("/teacher/{lessonId}/{roundId}")
    public ResponseEntity<ClassCheckInService.TeacherView> end(@RequestAttribute("currentUserId") long user,
                                                             @RequestAttribute("currentSessionId") String session,
                                                             @PathVariable String lessonId, @PathVariable String roundId) {
        return privateResponse(attendanceWrite.execute(user, session, () -> checkIns.end(user, lessonId, roundId)));
    }

    @GetMapping("/student")
    public ResponseEntity<ClassCheckInService.StudentDesk> student(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String sessionId,
            @CookieValue(value = CheckInDevice.COOKIE, required = false) String ticket,
            @CookieValue(value = CheckInBrowserCredentials.SESSION_COOKIE, required = false) String sessionProof,
            @RequestHeader(value = TeachingRequestGate.CHECK_IN_SCAN_HEADER, required = false) String scan,
            @RequestAttribute(value = TeachingRequestGate.CHECK_IN_SCAN_ARRIVED_AT, required = false) Instant scanArrival) {
        var desk = checkIns.student(user, device.digestIfPresent(ticket), sessionId, scan, scanArrival);
        if (desk.deviceBlocked()) {
            desk = desk.withBrowserVerification(null, null);
        } else if (desk.deviceReady()) {
            String keyDigest = browser.registeredKeyDigest(ticket);
            String context = keyDigest == null ? null : browser.signingContext(user, sessionId, ticket, sessionProof);
            desk = desk.withBrowserVerification(context, keyDigest);
        }
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        String cookie = device.issueCookieIfNeeded(ticket, sessionId);
        if (cookie != null) response.header(HttpHeaders.SET_COOKIE, cookie);
        if (!desk.browserVerified() && !desk.deviceBlocked()) {
            response.header(CheckInBrowserCredentials.CHALLENGE_HEADER, browser.challenge(user, sessionId).challenge());
        }
        return response.body(desk);
    }

    @PostMapping(value = "/student/{lessonId}/qr-location", consumes = "application/json")
    public ResponseEntity<ClassCheckInService.QrLocationClaim> admitQrLocation(
            @RequestAttribute("currentUserId") long user, @RequestAttribute("currentSessionId") String sessionId,
            @PathVariable String lessonId,
            @CookieValue(value = CheckInDevice.COOKIE, required = false) String ticket,
            @CookieValue(value = CheckInBrowserCredentials.SESSION_COOKIE, required = false) String sessionProof,
            HttpServletRequest request) throws IOException {
        byte[] body = TeachingController.boundedBody(request);
        String digest = browser.requireSignedAction(user, sessionId, ticket, sessionProof, "qr-location", lessonId, body,
                request.getHeader(CheckInBrowserCredentials.ACTION_KEY_HEADER),
                request.getHeader(CheckInBrowserCredentials.ACTION_SIGNATURE_HEADER));
        return privateResponse(checkIns.admitQrLocation(user, lessonId, digest, sessionId,
                TeachingController.parse(json, body, ClassCheckInService.QrLocationRequest.class)));
    }

    @PostMapping(value = {"/student/{lessonId}", "/student/{lessonId}/position", "/student/{lessonId}/scan"},
            consumes = "application/json")
    public ResponseEntity<ClassCheckInService.Receipt> submit(@RequestAttribute("currentUserId") long user,
                                                            @RequestAttribute("currentSessionId") String sessionId,
                                                            @PathVariable String lessonId,
                                                            @CookieValue(value = CheckInDevice.COOKIE, required = false) String ticket,
                                                            @CookieValue(value = CheckInBrowserCredentials.SESSION_COOKIE, required = false) String sessionProof,
                                                            HttpServletRequest request) throws IOException {
        request.setAttribute(SUBMISSION_REQUEST, Boolean.TRUE);
        byte[] body = TeachingController.boundedBody(request);
        String digest = browser.requireSignedAction(user, sessionId, ticket, sessionProof, "submit", lessonId, body,
                request.getHeader(CheckInBrowserCredentials.ACTION_KEY_HEADER),
                request.getHeader(CheckInBrowserCredentials.ACTION_SIGNATURE_HEADER));
        return privateResponse(checkIns.submit(user, lessonId, digest, sessionId,
                TeachingController.parse(json, body, ClassCheckInService.Submission.class)));
    }

    @GetMapping({"/status", "/student/status"})
    public ResponseEntity<ClassCheckInService.StudentStatus> status(@RequestAttribute("currentUserId") long user,
            @CookieValue(value = CheckInDevice.COOKIE, required = false) String ticket) {
        return privateResponse(checkIns.studentStatus(user, device.digestIfPresent(ticket)));
    }

    @GetMapping("/student/records")
    public ResponseEntity<ClassCheckInService.StudentRecords> records(@RequestAttribute("currentUserId") long user,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return privateResponse(checkIns.studentRecords(user, from, to));
    }

    private static <T> ResponseEntity<T> privateResponse(T payload) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(payload);
    }
}
