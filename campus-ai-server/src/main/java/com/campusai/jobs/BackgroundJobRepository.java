package com.campusai.jobs;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.time.LocalDate;
import java.time.ZoneId;

import static com.campusai.knowledge.KnowledgeFreshness.SOURCE_WITHDRAWN;

@Repository
public class BackgroundJobRepository {
    public static final String TEMPORARY_SOURCE_ERROR_PREFIX = "官网读取失败：暂时不可用，";
    private static final String DEFERRED_SOURCE_CHECK = "同一官网近期多次读取失败，已安排稍后重试";
    private static final int SCHEDULED_REFRESH_ATTEMPTS = 2;
    private static final int SCHEDULED_REFRESH_RETRY_SECONDS = 3_600;
    private static final int SOURCE_OUTAGE_SECONDS = 900;
    private static final int MANUAL_REFRESH_ATTEMPTS = 5;

    private final JdbcTemplate jdbc;

    public BackgroundJobRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void enqueueKnowledgeIndex(Long schoolId, Long documentId) {
        enqueueIndex(schoolId, documentId, schoolId + ":" + documentId);
    }

    public void enqueueKnowledgeIndex(Long schoolId, Long documentId, String revisionTag) {
        if (revisionTag == null || !revisionTag.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("资料索引版本无效");
        enqueueIndex(schoolId, documentId, schoolId + ":" + documentId + ":" + revisionTag);
    }

    private void enqueueIndex(Long schoolId, Long documentId, String dedupe) {
        jdbc.update("INSERT INTO background_jobs (school_id, job_type, ref_id, dedupe_key) "
                        + "VALUES (?, 'KNOWLEDGE_INDEX', ?, ?) ON DUPLICATE KEY UPDATE "
                        // MySQL evaluates assignments left to right: change status only after its guards.
                        + "attempt_count = CASE WHEN status = 'FAILED' THEN 0 ELSE attempt_count END, "
                        + "available_at = CASE WHEN status = 'FAILED' THEN CURRENT_TIMESTAMP ELSE available_at END, "
                        + "last_error = CASE WHEN status = 'FAILED' THEN NULL ELSE last_error END, "
                        + "status = CASE WHEN status = 'FAILED' THEN 'PENDING' ELSE status END",
                schoolId, documentId, dedupe);
    }

    @Transactional
    public void enqueueKnowledgeRefresh(Long schoolId, Long documentId) {
        if (!"PUBLISHED".equals(lockSourceStatus(schoolId, documentId)) || activeSourceCheck(schoolId, documentId) != null) return;
        String date = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString();
        String dedupe = schoolId + ":" + documentId + ":" + date;
        jdbc.update("INSERT INTO background_jobs (school_id, job_type, ref_id, dedupe_key, max_attempts) "
                        + "VALUES (?, 'KNOWLEDGE_REFRESH', ?, ?, ?) ON DUPLICATE KEY UPDATE id = id",
                schoolId, documentId, dedupe, SCHEDULED_REFRESH_ATTEMPTS);
    }

    @Transactional
    public Long enqueueKnowledgeRefreshNow(Long schoolId, Long documentId) {
        String status = lockSourceStatus(schoolId, documentId);
        if (!"PUBLISHED".equals(status) && !SOURCE_WITHDRAWN.equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "资料状态已变化，请刷新后核对");
        }
        Long active = activeSourceCheck(schoolId, documentId);
        if (active != null) {
            jdbc.update("""
                    UPDATE background_jobs SET max_attempts=?, available_at=CURRENT_TIMESTAMP, last_error=NULL
                    WHERE id=? AND status='PENDING' AND max_attempts=? AND (last_error=? OR last_error LIKE ?)
                    """, MANUAL_REFRESH_ATTEMPTS, active, SCHEDULED_REFRESH_ATTEMPTS,
                    DEFERRED_SOURCE_CHECK, TEMPORARY_SOURCE_ERROR_PREFIX + "%");
            return active;
        }
        String dedupe = schoolId + ":" + documentId + ":manual:" + UUID.randomUUID();
        jdbc.update("INSERT INTO background_jobs (school_id, job_type, ref_id, dedupe_key, max_attempts) "
                        + "VALUES (?, 'KNOWLEDGE_REFRESH', ?, ?, ?)", schoolId, documentId, dedupe, MANUAL_REFRESH_ATTEMPTS);
        return jdbc.queryForObject("SELECT id FROM background_jobs WHERE school_id=? "
                + "AND job_type='KNOWLEDGE_REFRESH' AND dedupe_key=?", Long.class, schoolId, dedupe);
    }

    private String lockSourceStatus(Long schoolId, Long documentId) {
        return jdbc.queryForList("SELECT status FROM knowledge_documents WHERE school_id=? AND id=? FOR UPDATE",
                String.class, schoolId, documentId).stream().findFirst().orElse(null);
    }

    private Long activeSourceCheck(Long schoolId, Long documentId) {
        return jdbc.queryForList("""
                SELECT id FROM background_jobs WHERE school_id=? AND ref_id=? AND job_type='KNOWLEDGE_REFRESH'
                  AND status IN ('PENDING', 'RUNNING')
                ORDER BY id LIMIT 1 FOR UPDATE
                """, Long.class, schoolId, documentId).stream().findFirst().orElse(null);
    }

    public static boolean isScheduledSourceRetry(String status, String reason, int maxAttempts) {
        return maxAttempts == SCHEDULED_REFRESH_ATTEMPTS && "PENDING".equals(status) && reason != null
                && (DEFERRED_SOURCE_CHECK.equals(reason) || reason.startsWith(TEMPORARY_SOURCE_ERROR_PREFIX));
    }

    boolean deferForSourceOutage(BackgroundJob job, String source) {
        if (!"KNOWLEDGE_REFRESH".equals(job.type()) || job.maxAttempts() != SCHEDULED_REFRESH_ATTEMPTS) return false;
        String origin = sourceOrigin(source);
        if (origin == null) return false;
        // Only distinct source pages with real, recent failures can defer checks. Deferred rows never extend this window.
        Integer seconds = jdbc.queryForObject("""
                WITH checks AS (
                    SELECT j.updated_at, j.status, SUBSTRING_INDEX(d.source_url, '?', 1) AS source_page
                    FROM background_jobs j
                    JOIN knowledge_documents d ON d.id=j.ref_id AND d.school_id=j.school_id
                    WHERE j.school_id=? AND j.job_type='KNOWLEDGE_REFRESH'
                      AND (j.status='DONE' OR (j.status IN ('FAILED', 'PENDING') AND j.last_error LIKE ?))
                      AND d.status='PUBLISHED' AND d.updated_at<=j.created_at
                      AND j.updated_at>DATE_SUB(CURRENT_TIMESTAMP, INTERVAL ? SECOND) AND j.updated_at<=CURRENT_TIMESTAMP
                      AND (LOWER(d.source_url)=? OR LOWER(d.source_url) LIKE ? OR LOWER(d.source_url) LIKE ?)
                ), success AS (SELECT MAX(updated_at) AS last_success FROM checks WHERE status='DONE')
                SELECT CASE WHEN COUNT(DISTINCT source_page) >= 2
                  THEN ? - TIMESTAMPDIFF(SECOND, MAX(updated_at), CURRENT_TIMESTAMP) ELSE 0 END
                FROM checks CROSS JOIN success
                WHERE checks.status<>'DONE' AND (last_success IS NULL OR updated_at>last_success)
                """, Integer.class, job.schoolId(), TEMPORARY_SOURCE_ERROR_PREFIX + "%",
                SOURCE_OUTAGE_SECONDS, origin, origin + "/%", origin + "?%", SOURCE_OUTAGE_SECONDS);
        if (seconds == null || seconds <= 0) return false;
        jdbc.update("""
                UPDATE background_jobs SET status='PENDING', locked_at=NULL,
                  attempt_count=attempt_count-1, available_at=DATE_ADD(CURRENT_TIMESTAMP, INTERVAL ? SECOND),
                  last_error=?
                WHERE id=? AND status='RUNNING' AND attempt_count=?
                """, seconds, DEFERRED_SOURCE_CHECK, job.id(), job.attemptCount());
        return true;
    }

    private static String sourceOrigin(String source) {
        try {
            URI uri = URI.create(source.strip());
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null && uri.getPort() == -1) {
                return "https://" + uri.getHost().toLowerCase(Locale.ROOT);
            }
        } catch (IllegalArgumentException invalid) {
            // The normal reader reports invalid source addresses.
        }
        return null;
    }

    @Transactional
    public BackgroundJob claim() {
        List<BackgroundJob> rows = jdbc.query("SELECT id, school_id, job_type, ref_id, "
                        + "attempt_count, max_attempts FROM background_jobs "
                        + "WHERE status = 'PENDING' AND available_at <= CURRENT_TIMESTAMP "
                        + "ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED",
                (result, row) -> new BackgroundJob(result.getLong("id"), result.getLong("school_id"),
                        result.getString("job_type"), (Long) result.getObject("ref_id"),
                        result.getInt("attempt_count") + 1, result.getInt("max_attempts")));
        if (rows.isEmpty()) return null;
        BackgroundJob job = rows.get(0);
        int updated = jdbc.update("UPDATE background_jobs SET status = 'RUNNING', locked_at = CURRENT_TIMESTAMP, "
                + "attempt_count = attempt_count + 1 WHERE id = ? AND status = 'PENDING'", job.id());
        return updated == 1 ? job : null;
    }

    public void cancel(Long id,String reason) {
        jdbc.update("UPDATE background_jobs SET status='CANCELLED',locked_at=NULL,last_error=? WHERE id=? AND status='RUNNING'",reason,id);
    }

    @Transactional
    public void complete(Long id) {
        int updated = jdbc.update("UPDATE background_jobs SET status = 'DONE', locked_at = NULL, last_error = NULL "
                + "WHERE id = ? AND status = 'RUNNING'", id);
        if (updated == 1) {
            var completed = jdbc.query(
                    "SELECT school_id, job_type, ref_id FROM background_jobs WHERE id = ?",
                    (rs, row) -> new BackgroundJob(id, rs.getLong("school_id"), rs.getString("job_type"),
                            (Long) rs.getObject("ref_id"), 0, 0),
                    id);
            if (!completed.isEmpty() && completed.get(0).refId() != null) {
                var item = completed.get(0);
                jdbc.update("""
                        UPDATE background_jobs
                        SET status = 'CANCELLED', locked_at = NULL, last_error = '已由后续成功同步自动恢复'
                        WHERE school_id = ? AND job_type = ? AND ref_id = ? AND status = 'FAILED' AND id <> ?
                        """, item.schoolId(), item.type(), item.refId(), id);
            }
        }
    }

    @Transactional
    public int dismissFailureGroup(Long schoolId, Long jobId) {
        var rows = jdbc.query(
                "SELECT job_type, ref_id FROM background_jobs WHERE id = ? AND school_id = ? AND status = 'FAILED'",
                (rs, row) -> new BackgroundJob(jobId, schoolId, rs.getString("job_type"),
                        (Long) rs.getObject("ref_id"), 0, 0),
                jobId, schoolId);
        if (rows.isEmpty()) return 0;
        var target = rows.get(0);
        if (target.refId() == null) {
            return jdbc.update("""
                    UPDATE background_jobs
                    SET status = 'CANCELLED', locked_at = NULL, last_error = '管理员已忽略该历史失败记录'
                    WHERE id = ? AND school_id = ? AND status = 'FAILED'
                    """, jobId, schoolId);
        }
        return jdbc.update("""
                UPDATE background_jobs
                SET status = 'CANCELLED', locked_at = NULL, last_error = '管理员已忽略该历史失败记录'
                WHERE school_id = ? AND job_type = ? AND ref_id = ? AND status = 'FAILED'
                """, schoolId, target.type(), target.refId());
    }

    @Transactional
    public int clearResolvedFailures(Long schoolId) {
        List<Long> ids = jdbc.queryForList("""
                SELECT f.id
                FROM background_jobs f
                LEFT JOIN knowledge_documents d
                  ON d.id = f.ref_id AND d.school_id = f.school_id
                  AND f.job_type IN ('KNOWLEDGE_REFRESH', 'KNOWLEDGE_INDEX')
                WHERE f.school_id = ? AND f.status = 'FAILED'
                  AND (
                    (f.job_type IN ('KNOWLEDGE_REFRESH', 'KNOWLEDGE_INDEX') AND (
                      d.id IS NULL
                      OR d.status <> 'PUBLISHED'
                      OR (d.expires_at IS NOT NULL AND d.expires_at <= CURRENT_TIMESTAMP)
                      OR EXISTS (SELECT 1 FROM knowledge_document_versions v WHERE v.supersedes_document_id = d.id)
                      OR f.last_error LIKE '%仅允许已配置的学校官网HTTPS链接%'
                    ))
                    OR (f.ref_id IS NOT NULL AND EXISTS (
                      SELECT 1 FROM background_jobs done
                      WHERE done.school_id = f.school_id AND done.job_type = f.job_type
                        AND done.ref_id = f.ref_id AND done.status = 'DONE'
                        AND (done.created_at > f.created_at OR (done.created_at = f.created_at AND done.id > f.id))
                    ))
                  )
                """, Long.class, schoolId);
        int cleared = 0;
        for (Long id : ids) {
            cleared += jdbc.update("""
                    UPDATE background_jobs
                    SET status = 'CANCELLED', locked_at = NULL, last_error = '已清理已恢复或失效的历史失败记录'
                    WHERE id = ? AND school_id = ? AND status = 'FAILED'
                    """, id, schoolId);
        }
        return cleared;
    }

    public void fail(BackgroundJob job, String error) {
        boolean exhausted = job.attemptCount() >= job.maxAttempts();
        boolean scheduledSourceOutage = !exhausted && "KNOWLEDGE_REFRESH".equals(job.type())
                && job.maxAttempts() == SCHEDULED_REFRESH_ATTEMPTS && error.startsWith(TEMPORARY_SOURCE_ERROR_PREFIX);
        int delaySeconds = scheduledSourceOutage ? SCHEDULED_REFRESH_RETRY_SECONDS
                : Math.min(300, 5 * (1 << Math.min(6, job.attemptCount())));
        jdbc.update("UPDATE background_jobs SET status = ?, locked_at = NULL, last_error = ?, "
                        + "available_at = DATE_ADD(CURRENT_TIMESTAMP, INTERVAL ? SECOND) "
                        + "WHERE id = ? AND status = 'RUNNING'",
                exhausted ? "FAILED" : "PENDING", error, delaySeconds, job.id());
    }

    public void failWithoutRetry(Long id, String error) {
        jdbc.update("UPDATE background_jobs SET status = 'FAILED', locked_at = NULL, last_error = ? "
                + "WHERE id = ? AND status = 'RUNNING'", error, id);
    }

    public int recoverStale() {
        return jdbc.update("UPDATE background_jobs SET "
                + "status = IF(attempt_count >= max_attempts, 'FAILED', 'PENDING'), locked_at = NULL, "
                + "last_error = 'worker interrupted before completion', available_at = CURRENT_TIMESTAMP "
                + "WHERE status = 'RUNNING' AND locked_at < DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 10 MINUTE)");
    }

    public boolean retryFailed(Long schoolId, Long id) {
        return jdbc.update("UPDATE background_jobs SET status = 'PENDING', attempt_count = 0, "
                        + "max_attempts = CASE WHEN job_type='KNOWLEDGE_REFRESH' THEN ? ELSE max_attempts END, "
                        + "available_at = CURRENT_TIMESTAMP, locked_at = NULL, last_error = NULL "
                        + "WHERE id = ? AND school_id = ? AND status = 'FAILED'", MANUAL_REFRESH_ATTEMPTS, id, schoolId) == 1;
    }
}
