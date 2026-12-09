package com.campusai.controller;

import com.campusai.jobs.BackgroundJobRepository;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.importing.KnowledgeImportPreviewService;
import com.campusai.service.UserService;
import com.campusai.user.entity.User;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/admin/background-jobs")
public class AdminBackgroundJobController {
    private static final int MAX_FAILURE_GROUPS = 500;
    private final JdbcTemplate jdbc;
    private final BackgroundJobRepository jobs;
    private final UserService users;
    private final KnowledgeImportPreviewService previews;
    private final boolean enabled;

    public AdminBackgroundJobController(JdbcTemplate jdbc, BackgroundJobRepository jobs, UserService users,
                                        KnowledgeImportPreviewService previews,
                                        @Value("${app.jobs.enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.users = users;
        this.previews = previews;
        this.enabled = enabled;
    }

    @GetMapping("/runtime")
    public ResponseEntity<RuntimeState> runtime(@RequestAttribute("currentUserId") Long userId,
                                                @RequestAttribute("currentUserRole") String role) {
        school(userId, role);
        // Configuration only: this does not claim a worker heartbeat or successful execution.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new RuntimeState(enabled));
    }

    @GetMapping("/source-checks")
    public ResponseEntity<List<SourceCheck>> sourceChecks(@RequestAttribute("currentUserId") Long userId,
                                                        @RequestAttribute("currentUserRole") String role,
                                                        @RequestParam("id") List<Long> ids) {
        Long schoolId = school(userId, role);
        if (ids.isEmpty() || ids.size()>20 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每次可核对 1 至 20 项来源检查");
        }
        var parameters = new java.util.ArrayList<Object>();
        parameters.add(schoolId);
        parameters.addAll(ids);
        String slots = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        var rows = jdbc.query("""
                SELECT id,ref_id,status,last_error,available_at,max_attempts FROM background_jobs
                WHERE school_id=? AND job_type='KNOWLEDGE_REFRESH' AND ref_id IS NOT NULL AND id IN (%s)
                """.formatted(slots), (row, index) -> new SourceCheck(row.getLong("id"), row.getLong("ref_id"),
                row.getString("status"), row.getString("last_error"),
                retryAt(row.getString("status"), row.getString("last_error"), row.getTimestamp("available_at"), row.getInt("max_attempts"))),
                parameters.toArray());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }

    @GetMapping
    public List<JobView> list(@RequestAttribute("currentUserId") Long userId,
                              @RequestAttribute("currentUserRole") String role,
                              @RequestParam(defaultValue = "FAILED") String status) {
        Long schoolId = school(userId, role);
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!List.of("PENDING", "RUNNING", "DONE", "FAILED").contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "任务状态无效");
        }
        return jdbc.query("""
                SELECT history.id, history.job_type, history.ref_id, history.status, history.attempt_count,
                       history.max_attempts, history.available_at, history.last_error, history.updated_at,
                       newer.id AS latest_id, newer.status AS latest_status, newer.created_at AS latest_created_at,
                       newer.updated_at AS latest_updated_at, newer.available_at AS latest_available_at,
                       newer.last_error AS latest_last_error, newer.max_attempts AS latest_max_attempts,
                       document.status AS reference_status,
                       document.updated_at AS reference_updated_at
                FROM (
                    SELECT id, school_id, job_type, ref_id, status, attempt_count, max_attempts,
                           available_at, last_error, updated_at
                    FROM background_jobs
                    WHERE school_id = ? AND status = ?
                    ORDER BY updated_at DESC, id DESC LIMIT 100
                ) history
                LEFT JOIN background_jobs newer ON history.status = 'FAILED' AND newer.id = (
                    SELECT attempt.id FROM background_jobs attempt
                    WHERE attempt.school_id = history.school_id AND attempt.job_type = history.job_type
                      AND attempt.ref_id = history.ref_id
                      AND attempt.status IN ('PENDING', 'RUNNING', 'DONE', 'FAILED')
                    ORDER BY attempt.created_at DESC, attempt.id DESC LIMIT 1
                )
                LEFT JOIN knowledge_documents document ON history.status = 'FAILED'
                    AND history.job_type IN ('KNOWLEDGE_REFRESH', 'KNOWLEDGE_INDEX')
                    AND document.id = history.ref_id AND document.school_id = history.school_id
                ORDER BY history.updated_at DESC, history.id DESC
                """,
                (row, index) -> job(row), schoolId, normalized);
    }

    @GetMapping("/failure-groups")
    public ResponseEntity<List<FailureGroupView>> failureGroups(@RequestAttribute("currentUserId") Long userId,
                                                                @RequestAttribute("currentUserRole") String role) {
        Long schoolId = school(userId, role);
        LocalDateTime now = KnowledgeFreshness.now();
        var rows = jdbc.query("""
                WITH failures AS (
                    SELECT history.*,
                        COUNT(*) OVER (PARTITION BY job_type, COALESCE(ref_id, -id)) AS failure_count,
                        ROW_NUMBER() OVER (PARTITION BY job_type, COALESCE(ref_id, -id)
                                          ORDER BY created_at DESC, id DESC) AS failure_rank
                    FROM background_jobs history
                    WHERE school_id = ? AND status = 'FAILED' AND job_type IN ('KNOWLEDGE_REFRESH', 'KNOWLEDGE_INDEX')
                )
                SELECT history.id, history.job_type, history.ref_id, history.status, history.attempt_count,
                    history.max_attempts, history.available_at, history.last_error, history.updated_at,
                    history.failure_count, COUNT(*) OVER () AS group_count,
                    newer.id AS latest_id, newer.status AS latest_status, newer.created_at AS latest_created_at,
                    newer.updated_at AS latest_updated_at, newer.available_at AS latest_available_at,
                    newer.last_error AS latest_last_error, newer.max_attempts AS latest_max_attempts,
                    document.id AS reference_id, document.status AS reference_status,
                    document.updated_at AS reference_updated_at, document.title, document.source_url,
                    document.effective_at, document.expires_at, document.reviewed_at,
                    EXISTS(SELECT 1 FROM knowledge_document_versions version
                        WHERE version.supersedes_document_id = document.id) AS superseded
                FROM failures history
                LEFT JOIN background_jobs newer ON newer.id = (
                    SELECT attempt.id FROM background_jobs attempt
                    WHERE attempt.school_id = history.school_id AND attempt.job_type = history.job_type
                        AND attempt.ref_id = history.ref_id AND attempt.status IN ('PENDING', 'RUNNING', 'DONE', 'FAILED')
                    ORDER BY attempt.created_at DESC, attempt.id DESC LIMIT 1
                )
                LEFT JOIN knowledge_documents document ON document.id = history.ref_id
                    AND document.school_id = history.school_id AND history.job_type IN ('KNOWLEDGE_REFRESH', 'KNOWLEDGE_INDEX')
                WHERE history.failure_rank = 1
                ORDER BY CASE WHEN document.status = 'PUBLISHED'
                    AND (document.effective_at IS NULL OR document.effective_at <= ?)
                    AND (document.expires_at IS NULL OR document.expires_at > ?)
                    AND (newer.status <> 'DONE' OR newer.created_at < document.updated_at) THEN 0 ELSE 1 END,
                    history.updated_at DESC, history.id DESC
                LIMIT ?
                """, (row, index) -> new FailureGroupView(job(row), reference(schoolId, row, now),
                        row.getInt("failure_count"), row.getInt("group_count")), schoolId, now, now, MAX_FAILURE_GROUPS);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }

    private JobView job(ResultSet row) throws SQLException {
        return new JobView(row.getLong("id"), row.getString("job_type"), (Long) row.getObject("ref_id"),
                row.getString("status"), row.getInt("attempt_count"), row.getInt("max_attempts"),
                time(row.getTimestamp("available_at")), row.getString("last_error"), time(row.getTimestamp("updated_at")),
                latestAttempt(row), row.getString("reference_status"), time(row.getTimestamp("reference_updated_at")));
    }

    private SourceReference reference(Long schoolId, ResultSet row, LocalDateTime now) throws SQLException {
        Long id = (Long) row.getObject("reference_id");
        if (id == null) return null;
        String state = row.getString("reference_status");
        if (row.getBoolean("superseded")) state = "SUPERSEDED";
        else if ("PUBLISHED".equals(state)) state = KnowledgeFreshness.businessStatus(
                time(row.getTimestamp("effective_at")), time(row.getTimestamp("expires_at")),
                time(row.getTimestamp("reviewed_at")), now).name();
        String url = row.getString("source_url");
        return new SourceReference(id, row.getString("title"), url, state, previews.allowsRefreshSourceUrl(schoolId, url));
    }

    private AttemptView latestAttempt(java.sql.ResultSet row) throws java.sql.SQLException {
        Long id = (Long) row.getObject("latest_id");
        return id == null ? null : new AttemptView(id, row.getString("latest_status"),
                time(row.getTimestamp("latest_created_at")), time(row.getTimestamp("latest_updated_at")),
                retryAt(row.getString("latest_status"), row.getString("latest_last_error"),
                        row.getTimestamp("latest_available_at"), row.getInt("latest_max_attempts")));
    }

    private static Instant retryAt(String status, String reason, java.sql.Timestamp availableAt, int maxAttempts) {
        return availableAt != null && BackgroundJobRepository.isScheduledSourceRetry(status, reason, maxAttempts)
                ? availableAt.toInstant() : null;
    }

    @PostMapping("/{id}/retry")
    public void retry(@RequestAttribute("currentUserId") Long userId,
                      @RequestAttribute("currentUserRole") String role,
                      @PathVariable Long id) {
        Long schoolId = school(userId, role);
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "后台任务执行已暂停，未重新排队");
        }
        if (!jobs.retryFailed(schoolId, id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "任务不存在或当前不可重试");
        }
    }

    @PostMapping("/{id}/dismiss")
    public ResponseEntity<java.util.Map<String, Object>> dismiss(
            @RequestAttribute("currentUserId") Long userId,
            @RequestAttribute("currentUserRole") String role,
            @PathVariable Long id) {
        Long schoolId = school(userId, role);
        int dismissed = jobs.dismissFailureGroup(schoolId, id);
        if (dismissed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该失败记录不存在或已处理");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(java.util.Map.of("dismissed", dismissed));
    }

    @PostMapping("/clear-resolved")
    public ResponseEntity<java.util.Map<String, Object>> clearResolved(
            @RequestAttribute("currentUserId") Long userId,
            @RequestAttribute("currentUserRole") String role) {
        Long schoolId = school(userId, role);
        int cleared = jobs.clearResolvedFailures(schoolId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(java.util.Map.of("cleared", cleared));
    }

    private Long school(Long userId, String role) {
        if (!"ADMIN".equals(role)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要管理员权限");
        User user = users.getById(userId);
        if (user == null || !"ADMIN".equals(user.getRole()) || user.getStatus() == null
                || user.getStatus() != 1) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "管理员账户无效");
        }
        return user.getSchoolId();
    }

    private LocalDateTime time(java.sql.Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    public record JobView(Long id, String type, Long refId, String status, int attemptCount,
                          int maxAttempts, LocalDateTime availableAt, String lastError,
                          LocalDateTime updatedAt, AttemptView latestAttempt,
                          String referenceStatus, LocalDateTime referenceUpdatedAt) {}
    public record AttemptView(Long id, String status, LocalDateTime createdAt, LocalDateTime updatedAt,
                              @JsonInclude(JsonInclude.Include.NON_NULL) Instant retryAt) {}
    public record RuntimeState(boolean enabled) {}
    public record SourceCheck(Long jobId, Long documentId, String status, String lastError,
                              @JsonInclude(JsonInclude.Include.NON_NULL) Instant retryAt) {}
    public record SourceReference(Long id, String title, String sourceUrl, String lifecycle, boolean refreshAllowed) {}
    public record FailureGroupView(JobView latestFailure, SourceReference reference, int failureCount, int groupCount) {}
}
