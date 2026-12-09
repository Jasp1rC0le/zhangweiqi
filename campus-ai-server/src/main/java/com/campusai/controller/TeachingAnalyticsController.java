package com.campusai.controller;

import com.campusai.teaching.AttendanceRegisterService;
import com.campusai.teaching.TeachingAnalyticsService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/teaching/analytics")
public class TeachingAnalyticsController {
    private final TeachingAnalyticsService service;
    private final AttendanceRegisterService register;

    public TeachingAnalyticsController(TeachingAnalyticsService service, AttendanceRegisterService register) {
        this.service = service;
        this.register = register;
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> invalidParameter() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(Map.of("message", "日期或页码格式无效，请重新选择"));
    }

    @GetMapping("/options")
    public ResponseEntity<List<TeachingAnalyticsService.ScopeClass>> options(@RequestAttribute("currentUserId") long actor,
                                                                            @RequestParam String view) {
        return response(service.scopeOptions(actor, view));
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> overview(@RequestAttribute("currentUserId") long actor,
            @RequestParam String view, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) String semester,
            @RequestParam(required = false) String classId, @RequestParam(required = false) String majorClassId, @RequestParam(required = false) String lessonId,
            @RequestParam(required = false) String studentId, @RequestParam(required = false) String teacherKey) {
        return response(service.dashboard(actor, filter(actor, view, from, to, semester, classId, majorClassId, lessonId, studentId, teacherKey)));
    }

    @GetMapping("/lessons")
    public ResponseEntity<Map<String, Object>> lessons(@RequestAttribute("currentUserId") long actor,
            @RequestParam String view, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) String semester,
            @RequestParam(required = false) String classId, @RequestParam(required = false) String majorClassId, @RequestParam(required = false) String lessonId,
            @RequestParam(required = false) String studentId, @RequestParam(required = false) String teacherKey,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "false") boolean startedOnly) {
        return response(service.lessons(actor, filter(actor, view, from, to, semester, classId, majorClassId, lessonId, studentId, teacherKey), page, startedOnly));
    }

    @GetMapping("/students")
    public ResponseEntity<Map<String, Object>> students(@RequestAttribute("currentUserId") long actor,
            @RequestParam String view, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) String semester,
            @RequestParam(required = false) String classId, @RequestParam(required = false) String majorClassId, @RequestParam(required = false) String lessonId,
            @RequestParam(required = false) String studentId, @RequestParam(required = false) String teacherKey,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "") String search) {
        return response(service.students(actor, filter(actor, view, from, to, semester, classId, majorClassId, lessonId, studentId, teacherKey), page, search));
    }

    @GetMapping("/teachers")
    public ResponseEntity<Map<String, Object>> teachers(@RequestAttribute("currentUserId") long actor,
            @RequestParam String view, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) String semester,
            @RequestParam(required = false) String classId, @RequestParam(required = false) String majorClassId, @RequestParam(required = false) String lessonId,
            @RequestParam(required = false) String studentId, @RequestParam(required = false) String teacherKey,
            @RequestParam(defaultValue = "0") int page) {
        return response(service.teachers(actor, filter(actor, view, from, to, semester, classId, majorClassId, lessonId, studentId, teacherKey), page));
    }

    private TeachingAnalyticsService.Filter filter(long actor, String view, LocalDate from, LocalDate to,
            String semester, String classId, String majorClassId, String lessonId, String studentId, String teacherKey) {
        String selected = Objects.toString(semester, "").trim();
        if (!selected.isEmpty() && from == null && to == null) {
            var term = register.resolveSemester(actor, view, selected);
            from = term.from();
            to = term.to();
            selected = term.name();
        }
        return new TeachingAnalyticsService.Filter(view, from, to, classId, lessonId, studentId, teacherKey,
                null, !selected.isEmpty(), "ALL", selected).withMajorClassId(majorClassId);
    }

    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
