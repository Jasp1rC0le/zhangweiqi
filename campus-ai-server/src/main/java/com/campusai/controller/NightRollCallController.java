package com.campusai.controller;

import com.campusai.security.CheckInBrowserCredentials;
import com.campusai.security.CheckInDevice;
import com.campusai.teaching.CheckInDeviceReviews.ApprovalReceipt;
import com.campusai.teaching.ClassCheckInService.DeviceReviewLookup;
import com.campusai.teaching.ClassCheckInService.DeviceReviewRow;
import com.campusai.teaching.NightRollCallService;
import com.campusai.teaching.TeacherAttendanceWrite;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
public class NightRollCallController {
    private static final String API = "/api/teaching/night-roll-call";
    // This path receives the narrow classroom browser cookies. Staff and general attendance routes do not.
    private static final String SIGN_IN = "/api/teaching/check-in/student/night-roll-call";
    private static final String DEVICE_REVIEWS = API + "/staff/rounds/{roundId}/device-reviews";
    private final NightRollCallService service;
    private final TeacherAttendanceWrite write;
    private final CheckInDevice device;
    private final CheckInBrowserCredentials browser;
    private final ObjectMapper json;

    public NightRollCallController(NightRollCallService service, TeacherAttendanceWrite write,
            CheckInDevice device, CheckInBrowserCredentials browser, ObjectMapper json) {
        this.service = service;
        this.write = write;
        this.device = device;
        this.browser = browser;
        this.json = json;
    }

    @GetMapping(API + "/student")
    public ResponseEntity<NightRollCallService.StudentDesk> student(@RequestAttribute("currentUserId") long user) {
        return privateResponse(service.student(user));
    }

    public record StudentDesk(Instant serverNow, int maxAccuracyMeters, List<NightRollCallService.StudentRound> rounds,
            boolean deviceBlocked, boolean deviceReady, boolean browserVerified, String signingContext, String browserKeyDigest,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean otherStudentReviewPending, NightRollCallService.CheckInWindow checkInWindow) {}

    @GetMapping(SIGN_IN)
    public ResponseEntity<StudentDesk> studentWithDevice(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session,
            @CookieValue(value = CheckInDevice.COOKIE, required = false) String ticket,
            @CookieValue(value = CheckInBrowserCredentials.SESSION_COOKIE, required = false) String sessionProof,
            @RequestParam(required = false) LocalDate date) {
        String digest = device.digestIfPresent(ticket);
        String context = browser.signingContext(user, session, ticket, sessionProof);
        boolean ownedByAnother = browser.ownedByAnotherStudent(user, digest);
        var desk = service.student(user, ownedByAnother || context == null ? null : session,
                ownedByAnother ? null : digest, date);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        boolean waiting = desk.rounds().stream().anyMatch(round -> round.status() == NightRollCallService.Status.WAITING);
        boolean blocked = waiting && (ownedByAnother || desk.otherStudentReviewPending());
        boolean available = !blocked && desk.rounds().stream()
                .anyMatch(round -> round.status() == NightRollCallService.Status.WAITING && !round.browserReserved());
        String key = available ? browser.registeredKeyDigest(ticket) : null;
        boolean verified = key != null && context != null;
        if (available && !verified) {
            String cookie = device.issueCookieIfNeeded(ticket, session);
            if (cookie != null) response.header(HttpHeaders.SET_COOKIE, cookie);
            response.header(CheckInBrowserCredentials.CHALLENGE_HEADER, browser.challenge(user, session).challenge());
        }
        return response.body(new StudentDesk(desk.serverNow(), desk.maxAccuracyMeters(), desk.rounds(),
                blocked, digest != null, verified, verified ? context : null, key,
                desk.otherStudentReviewPending(), desk.checkInWindow()));
    }

    @PostMapping(value = SIGN_IN + "/{roundId}", consumes = "application/json")
    public ResponseEntity<NightRollCallService.StudentRound> checkIn(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session, @PathVariable String roundId,
            @CookieValue(value = CheckInDevice.COOKIE, required = false) String ticket,
            @CookieValue(value = CheckInBrowserCredentials.SESSION_COOKIE, required = false) String sessionProof,
            HttpServletRequest request) throws IOException {
        byte[] body = TeachingController.boundedBody(request);
        String digest = browser.requireSignedAction(user, session, ticket, sessionProof, "night-roll-call", roundId, body,
                request.getHeader(CheckInBrowserCredentials.ACTION_KEY_HEADER),
                request.getHeader(CheckInBrowserCredentials.ACTION_SIGNATURE_HEADER));
        var position = TeachingController.parse(json, body, NightRollCallService.Position.class);
        return privateResponse(write.execute(user, session, () -> service.checkIn(user, session, roundId, digest, position)));
    }

    @GetMapping(API + "/staff")
    public ResponseEntity<NightRollCallService.StaffDesk> staff(@RequestAttribute("currentUserId") long user,
            @RequestParam String view, @RequestParam(required = false) LocalDate date) {
        return privateResponse(service.staff(user, view, date));
    }

    @GetMapping(API + "/staff/classes/{classId}")
    public ResponseEntity<NightRollCallService.ClassDetail> classDetail(@RequestAttribute("currentUserId") long user,
            @RequestParam String view, @PathVariable String classId, @RequestParam(required = false) LocalDate date) {
        return privateResponse(service.classDetail(user, view, classId, date));
    }

    @PostMapping(value = API + "/staff/classes/{classId}", consumes = "application/json")
    public ResponseEntity<NightRollCallService.Round> start(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session, @PathVariable String classId,
            HttpServletRequest request) throws IOException {
        var input = TeachingController.bounded(json, request, NightRollCallService.Start.class);
        return privateResponse(write.execute(user, session, () -> service.start(user, classId, input)));
    }

    @PostMapping(value = API + "/staff/rounds/{roundId}/students/{studentId}/follow-up", consumes = "application/json")
    public ResponseEntity<NightRollCallService.Member> followUp(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session, @RequestParam String view,
            @PathVariable String roundId, @PathVariable String studentId, HttpServletRequest request) throws IOException {
        var input = TeachingController.bounded(json, request, NightRollCallService.FollowUpInput.class);
        return privateResponse(write.execute(user, session, () -> service.followUp(user, view, roundId, studentId, input)));
    }

    @GetMapping(DEVICE_REVIEWS)
    public ResponseEntity<List<DeviceReviewRow>> pendingDevices(@RequestAttribute("currentUserId") long user,
            @PathVariable String roundId) {
        return privateResponse(service.pendingDevices(user, roundId));
    }

    @PostMapping(value = DEVICE_REVIEWS + "/lookup", consumes = "application/json")
    public ResponseEntity<DeviceReviewRow> lookupDevice(@RequestAttribute("currentUserId") long user,
            @PathVariable String roundId, HttpServletRequest request) throws IOException {
        var input = TeachingController.bounded(json, request, DeviceReviewLookup.class);
        return privateResponse(service.findPendingDevice(user, roundId, input));
    }

    @PostMapping(value = DEVICE_REVIEWS + "/{requestId}", consumes = "application/json")
    public ResponseEntity<NightRollCallService.StudentRound> approveDevice(@RequestAttribute("currentUserId") long user,
            @RequestAttribute("currentSessionId") String session, @PathVariable String roundId,
            @PathVariable String requestId, HttpServletRequest request) throws IOException {
        var input = TeachingController.bounded(json, request, NightRollCallService.DeviceReviewInput.class);
        return privateResponse(write.execute(user, session, () -> service.approveDevice(user, roundId, requestId, input)));
    }

    @GetMapping(DEVICE_REVIEWS + "/{requestId}/receipt")
    public ResponseEntity<ApprovalReceipt> deviceApprovalReceipt(@RequestAttribute("currentUserId") long user,
            @PathVariable String roundId, @PathVariable String requestId) {
        return privateResponse(service.deviceApprovalReceipt(user, roundId, requestId));
    }

    private static <T> ResponseEntity<T> privateResponse(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
