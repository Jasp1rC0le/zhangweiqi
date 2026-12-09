package com.campusai.knowledge.importing;

import com.campusai.jobs.BackgroundJobRepository;
import com.campusai.knowledge.KnowledgeFreshness;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.time.LocalDateTime;
import java.util.List;

@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class KnowledgeRefreshScheduler {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeRefreshScheduler.class);
    private static final int BATCH_SIZE = 20;
    private static final String OLD_FORMAT_FAILURE = "官网读取失败：" + KnowledgeImportPreviewService.HTML_OR_PDF_REQUIRED;
    private final JdbcTemplate jdbc;
    private final BackgroundJobRepository jobs;
    private final KnowledgeImportPreviewService previews;

    public KnowledgeRefreshScheduler(JdbcTemplate jdbc, BackgroundJobRepository jobs,
                                     KnowledgeImportPreviewService previews) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.previews = previews;
    }

    // Keep the four daily batches in hours when the official sites respond reliably.
    @Scheduled(cron = "${app.knowledge.refresh-cron:0 0 8,11,14,17 * * *}", zone = "Asia/Shanghai")
    public void enqueueRefreshes() {
        LocalDateTime now = KnowledgeFreshness.now();
        // Read through ineligible URLs before applying the batch limit, using the same policy as the importer.
        List<RefreshTarget> documents;
        try (var targets = jdbc.queryForStream("""
                SELECT document.id, document.school_id, document.source_url, terminal.last_error
                FROM knowledge_documents document
                LEFT JOIN background_jobs terminal ON terminal.id = (
                    SELECT history.id FROM background_jobs history
                    WHERE history.school_id = document.school_id AND history.ref_id = document.id
                      AND history.job_type = 'KNOWLEDGE_REFRESH' AND history.status IN ('DONE', 'FAILED')
                      AND history.created_at >= document.updated_at
                    ORDER BY history.created_at DESC, history.id DESC LIMIT 1)
                WHERE document.status = 'PUBLISHED' AND document.source_url IS NOT NULL
                  AND (document.effective_at IS NULL OR document.effective_at <= ?)
                  AND (document.expires_at IS NULL OR document.expires_at > ?)
                  AND NOT EXISTS (SELECT 1 FROM knowledge_document_versions version
                    WHERE version.supersedes_document_id = document.id)
                  AND NOT EXISTS (SELECT 1 FROM background_jobs active
                    WHERE active.school_id = document.school_id AND active.ref_id = document.id
                      AND active.job_type = 'KNOWLEDGE_REFRESH' AND active.status IN ('PENDING', 'RUNNING'))
                  AND (terminal.id IS NULL OR terminal.status = 'DONE' OR terminal.last_error = ?
                    OR (terminal.updated_at <= ? AND (terminal.last_error LIKE ?
                      OR terminal.last_error IN ('官网读取失败：官网响应超时，未取得网页内容',
                        '官网读取失败：连接官网超时，未取得网页内容',
                        '官网读取失败：网页正文读取超时，请稍后重试或改用文件上传'))))
                  AND NOT EXISTS (SELECT 1 FROM background_jobs today
                    WHERE today.school_id = document.school_id AND today.ref_id = document.id
                      AND today.job_type = 'KNOWLEDGE_REFRESH'
                      AND today.dedupe_key = CONCAT(document.school_id, ':', document.id, ':', ?))
                ORDER BY (SELECT MAX(history.created_at) FROM background_jobs history
                    WHERE history.school_id = document.school_id AND history.ref_id = document.id
                      AND history.job_type = 'KNOWLEDGE_REFRESH') ASC, document.updated_at ASC, document.id ASC
                """,
                (result, row) -> new RefreshTarget(result.getLong("id"), result.getLong("school_id"),
                        result.getString("source_url"), result.getString("last_error")),
                now, now, OLD_FORMAT_FAILURE, now.minusDays(1), BackgroundJobRepository.TEMPORARY_SOURCE_ERROR_PREFIX + "%",
                now.toLocalDate().toString())) {
            documents = targets.filter(target -> previews.allowsRefreshSourceUrl(target.schoolId(), target.sourceUrl())
                            && (!OLD_FORMAT_FAILURE.equals(target.lastError())
                                || previews.supportsImageRefresh(target.sourceUrl())))
                    .limit(BATCH_SIZE).toList();
        }
        documents.forEach(item -> jobs.enqueueKnowledgeRefresh(item.schoolId(), item.documentId()));
        if (!documents.isEmpty()) log.info("已安排 {} 份官网资料执行更新检查", documents.size());
    }

    private record RefreshTarget(Long documentId, Long schoolId, String sourceUrl, String lastError) {}
}
