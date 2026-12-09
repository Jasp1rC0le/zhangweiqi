package com.campusai.knowledge.importing;

import com.campusai.dto.CreateKnowledgeDocumentRequest;
import com.campusai.dto.KnowledgeImportPreview;
import com.campusai.dto.KnowledgeImportResponse;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.entity.KnowledgeDocument;
import com.campusai.mapper.KnowledgeDocumentMapper;
import com.campusai.search.CetAdmissionNotice;
import com.campusai.service.KnowledgeDocumentService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.campusai.knowledge.KnowledgeFreshness.SOURCE_WITHDRAWN;

@Service
public class KnowledgeSourceRefreshService {
    // Old installations can already contain multiple unresolved snapshots for the same document.
    private static final String LATEST_CANDIDATE = """
            NOT EXISTS (
                SELECT 1 FROM knowledge_update_candidates newer
                WHERE newer.school_id = candidate.school_id AND newer.document_id = candidate.document_id
                  AND newer.source_url = candidate.source_url AND newer.previous_hash = candidate.previous_hash
                  AND newer.status IN ('PENDING','READY','INCOMPLETE')
                  AND (newer.detected_at > candidate.detected_at
                       OR (newer.detected_at = candidate.detected_at AND newer.id > candidate.id))
            )
            """;

    private final KnowledgeImportPreviewService previews;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeDocumentService documentService;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate observations;

    public KnowledgeSourceRefreshService(KnowledgeImportPreviewService previews,
                                         KnowledgeDocumentMapper documents,
                                         KnowledgeDocumentService documentService,
                                         JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.previews = previews;
        this.documents = documents;
        this.documentService = documentService;
        this.jdbc = jdbc;
        this.observations = new TransactionTemplate(transactions);
    }

    public String sourceUrlForRefresh(Long schoolId, Long documentId) {
        var document = documents.findByIdAndSchoolId(documentId, schoolId);
        return activeSource(document) ? document.getSourceUrl() : null;
    }

    public void requireRefreshableDocument(KnowledgeDocument document) {
        if (!activeSource(document)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "资料当前不可自动检查，请先核对来源和有效期");
        }
        previews.validateRefreshSourceUrl(document.getSchoolId(), document.getSourceUrl());
    }

    public boolean automaticRefreshAllowed(KnowledgeDocument document) {
        return activeSource(document) && previews.allowsRefreshSourceUrl(document.getSchoolId(), document.getSourceUrl());
    }

    private boolean activeSource(KnowledgeDocument document) {
        return document != null && ("PUBLISHED".equals(document.getStatus()) || SOURCE_WITHDRAWN.equals(document.getStatus()))
                && !Boolean.TRUE.equals(document.getHasSuccessor())
                && document.getSourceUrl() != null && !document.getSourceUrl().isBlank()
                && KnowledgeFreshness.businessStatus(document.getEffectiveAt(), document.getExpiresAt(), document.getReviewedAt(),
                        KnowledgeFreshness.now()) == KnowledgeFreshness.BusinessStatus.ACTIVE;
    }

    public void check(Long schoolId, Long documentId) {
        KnowledgeDocument document = documents.findByIdAndSchoolId(documentId, schoolId);
        if (!activeSource(document)) {
            throw new IllegalArgumentException("document is not refreshable");
        }
        boolean restoring = SOURCE_WITHDRAWN.equals(document.getStatus());
        Long withdrawal = restoring ? currentWithdrawal(schoolId, documentId) : null;
        if (restoring && withdrawal == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "来源撤销记录待核对");
        KnowledgeImportPreview preview;
        try {
            preview = previews.refresh(schoolId, document.getSourceUrl());
        } catch (OfficialSourceWithdrawal.Confirmed gone) {
            observations.executeWithoutResult(transaction -> holdWithdrawnSource(schoolId, document, gone.notice()));
            return;
        }
        boolean examNotice = CetAdmissionNotice.isExamBoardNoticeUrl(preview.sourceUrl());
        if (examNotice && !CetAdmissionNotice.matchesExamBoardEdition(preview.sourceUrl(), document.getTitle(), preview.content())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "考试须知批次或类别与当前资料不一致，请核对新版来源");
        }
        if (preview.warnings() != null && preview.warnings().contains(OfficialHtmlContent.FALLBACK_WARNING)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "该页面未定位独立正文，请人工核对；未把导航或推荐新闻计为来源更新");
        }
        List<String> warnings = preview.warnings() == null ? List.of() : preview.warnings();
        List<String> unreadResources = preview.unreadResources() == null ? List.of() : preview.unreadResources();
        boolean incomplete = !unreadResources.isEmpty() || OfficialHtmlContent.requiresManualReview(warnings);
        if (restoring && incomplete)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "恢复页面的正文或附件未完整核读，仍暂停引用");
        if (restoring) {
            String content = normalize(preview.content());
            observations.executeWithoutResult(transaction -> {
                var locked = documents.findLockedByIdAndSchoolId(documentId, schoolId);
                requireSameBase(document, locked);
                if (!Objects.equals(withdrawal, currentWithdrawal(schoolId, documentId)))
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "官网撤销状态已更新，请重新检查来源");
                String fingerprint = restorationHash(content, withdrawal);
                jdbc.update("UPDATE knowledge_update_candidates SET status='STALE_SOURCE' WHERE school_id=? AND document_id=? "
                        + "AND status='RESTORE_READY' AND detected_hash<>?", schoolId, documentId, fingerprint);
                saveCandidate(document, preview.title(), content, fingerprint, "RESTORE_READY");
            });
            return;
        }
        String content = normalize(preview.content());
        if (incomplete) {
            content += "\n\n[提取尚不完整，仅供核对，不可直接发布]\n" + String.join("\n", warnings);
            if (!unreadResources.isEmpty()) {
                content += "\n[尚未核读的资源链接]\n" + String.join("\n", unreadResources.stream().sorted().toList());
            }
            content = normalize(content);
        }
        String title = examNotice || "IMAGE".equals(preview.sourceType()) ? document.getTitle() : preview.title();
        String observedContent = content;
        boolean historical = Boolean.TRUE.equals(observations.execute(transaction ->
                recordObservation(document, title, observedContent, incomplete)));
        if (historical) {
            // Outside the transaction so the stale suggestions remain closed even when the job needs manual review.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "官网正文回到已处理的历史快照，请人工核对原文和资料");
        }
    }

    private boolean recordObservation(KnowledgeDocument observed, String title, String content, boolean incomplete) {
        Long schoolId = observed.getSchoolId();
        Long documentId = observed.getId();
        // Fetch before taking the row lock. Recheck the baseline, then serialize source observations with editorial decisions.
        KnowledgeDocument document = documents.findLockedByIdAndSchoolId(documentId, schoolId);
        requireSameBase(observed, document);
        String detectedHash = sha256(content);
        String reviewedSourceHash = incomplete ? null : reviewedSourceHash(schoolId, documentId, document.getSourceUrl());
        // Knowledge text may be a curated summary. Only a reviewed fetched snapshot is a source baseline.
        // Never borrow an unrelated document's review just because its URL happens to match.
        boolean unchanged = !incomplete
                && detectedHash.equals(reviewedSourceHash == null ? document.getContentHash() : reviewedSourceHash);
        supersedeCandidates(document, unchanged ? "" : detectedHash);
        if (unchanged) return false;
        List<String> existingStatuses = jdbc.queryForList("SELECT status FROM knowledge_update_candidates "
                        + "WHERE document_id = ? AND school_id = ? AND detected_hash = ?",
                String.class, documentId, schoolId, detectedHash);
        if (incomplete && existingStatuses.contains("DISMISSED_PARTIAL")) {
            // An ignored partial snapshot is not a verified source baseline. An unchanged
            // recheck may finish normally, but never promotes it or overwrites its review.
            Integer sameIgnoredSnapshot = jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_update_candidates "
                            + "WHERE document_id = ? AND school_id = ? AND detected_hash = ? "
                            + "AND source_url = ? AND previous_hash = ? AND status = 'DISMISSED_PARTIAL' "
                            + "AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL",
                    Integer.class, documentId, schoolId, detectedHash, document.getSourceUrl(), document.getContentHash());
            if (Integer.valueOf(1).equals(sameIgnoredSnapshot)) return false;
        }
        if (!existingStatuses.isEmpty() && !List.of("PENDING", "READY", "INCOMPLETE", "STALE_SOURCE").contains(existingStatuses.get(0))) {
            // The legacy unique key cannot represent A -> B -> A without overwriting review history.
            // Fail visibly instead of pretending this rollback was checked or silently reusing A's old decision.
            return true;
        }
        saveCandidate(document, title, content, detectedHash, incomplete ? "INCOMPLETE" : "READY");
        return false;
    }

    private void supersedeCandidates(KnowledgeDocument document, String retainedHash) {
        jdbc.update("""
                UPDATE knowledge_update_candidates SET status = 'STALE_SOURCE'
                WHERE school_id = ? AND document_id = ? AND status IN ('PENDING','READY','INCOMPLETE')
                  AND detected_hash <> ?
                """, document.getSchoolId(), document.getId(), retainedHash);
    }

    private void requireSameBase(KnowledgeDocument observed, KnowledgeDocument current) {
        if (!activeSource(current) || !Objects.equals(observed.getStatus(), current.getStatus())
                || !Objects.equals(observed.getContentHash(), current.getContentHash())
                || !Objects.equals(observed.getSourceUrl(), current.getSourceUrl()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "来源检查期间原资料已变化，请重新检查");
    }

    private void holdWithdrawnSource(Long schoolId, KnowledgeDocument observed, String notice) {
        var copies = documents.lockCurrentCopiesOfSource(schoolId, observed.getSourceUrl()).stream()
                .filter(document -> Objects.equals(document.getSourceUrl(), observed.getSourceUrl())).toList();
        if (copies.stream().noneMatch(document -> Objects.equals(document.getId(), observed.getId())
                && Objects.equals(document.getContentHash(), observed.getContentHash())))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "官网检查期间原资料已变化，请重新检查");
        String fingerprint = sha256(notice + "\n" + UUID.randomUUID());
        for (var copy : copies) {
            if ("PUBLISHED".equals(copy.getStatus())
                    && documents.updateStatus(copy.getId(), schoolId, "PUBLISHED", SOURCE_WITHDRAWN) != 1)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "资料状态已变化，请重新检查");
            jdbc.update("UPDATE knowledge_update_candidates SET status='STALE_SOURCE' "
                    + "WHERE school_id=? AND document_id=? AND status IN ('PENDING','READY','INCOMPLETE','RESTORE_READY','WITHDRAWN')",
                    schoolId, copy.getId());
            saveCandidate(copy, copy.getTitle(), notice, fingerprint, "WITHDRAWN");
        }
    }

    private Long currentWithdrawal(Long schoolId, Long documentId) {
        return jdbc.queryForList("SELECT id FROM knowledge_update_candidates WHERE school_id=? AND document_id=? "
                + "AND status='WITHDRAWN' ORDER BY id DESC LIMIT 1", Long.class, schoolId, documentId)
                .stream().findFirst().orElse(null);
    }

    private String restorationHash(String content, Long withdrawal) {
        return sha256(content + "\n恢复来源撤销记录 " + withdrawal);
    }

    private void saveCandidate(KnowledgeDocument document, String title, String content, String detectedHash, String status) {
        jdbc.update("INSERT INTO knowledge_update_candidates "
                        + "(school_id, document_id, source_url, detected_title, detected_content, "
                        + "previous_hash, detected_hash, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE detected_at = CURRENT_TIMESTAMP, "
                        + "previous_hash = CASE WHEN status IN ('PENDING','READY','INCOMPLETE','RESTORE_READY','STALE_SOURCE') "
                        + "THEN VALUES(previous_hash) ELSE previous_hash END, "
                        + "status = CASE WHEN status IN ('PENDING','READY','INCOMPLETE','RESTORE_READY','STALE_SOURCE') THEN VALUES(status) ELSE status END",
                document.getSchoolId(), document.getId(), document.getSourceUrl(), title, content,
                document.getContentHash(), detectedHash, status);
    }

    private String reviewedSourceHash(Long schoolId, Long documentId, String sourceUrl) {
        var snapshots = jdbc.query("SELECT candidate.detected_hash, "
                        + "CASE WHEN candidate.status='RESTORED' THEN candidate.detected_content END AS restored_content "
                        + "FROM knowledge_update_candidates candidate "
                        + "INNER JOIN knowledge_documents reviewed_document "
                        + "ON reviewed_document.id = candidate.document_id AND reviewed_document.school_id = candidate.school_id "
                        + "INNER JOIN knowledge_documents current_document "
                        + "ON current_document.id = ? AND current_document.school_id = candidate.school_id "
                        + "LEFT JOIN knowledge_document_versions reviewed_version ON reviewed_version.document_id = reviewed_document.id "
                        + "LEFT JOIN knowledge_document_versions current_version ON current_version.document_id = current_document.id "
                        + "WHERE candidate.school_id = ? AND candidate.source_url = ? "
                        + "AND candidate.status IN ('APPLIED', 'DISMISSED', 'RESTORED') "
                        + "AND candidate.reviewed_by IS NOT NULL AND candidate.reviewed_at IS NOT NULL "
                        + "AND COALESCE(reviewed_version.root_document_id, reviewed_document.id) "
                        + "= COALESCE(current_version.root_document_id, current_document.id) "
                        + "ORDER BY candidate.reviewed_at DESC, candidate.id DESC LIMIT 1",
                (row, index) -> new ReviewedSnapshot(row.getString("detected_hash"), row.getString("restored_content")),
                documentId, schoolId, sourceUrl);
        if (snapshots.isEmpty()) return null;
        var reviewed = snapshots.get(0);
        // A restored candidate's key also contains the withdrawal episode; normal checks compare only the text.
        if (reviewed.restoredContent() != null) return sha256(normalize(reviewed.restoredContent()));
        String hash = reviewed.hash();
        return hash != null && hash.matches("[0-9a-f]{64}") ? hash : null;
    }

    public List<KnowledgeUpdateCandidate> pending(Long schoolId) {
        Timestamp now = Timestamp.valueOf(KnowledgeFreshness.now());
        return jdbc.query("""
                        SELECT candidate.id, candidate.document_id, candidate.source_url,
                               document.title current_title, candidate.detected_title,
                               candidate.detected_content, candidate.status, candidate.detected_at
                        FROM knowledge_update_candidates candidate JOIN knowledge_documents document
                          ON document.id = candidate.document_id AND document.school_id = candidate.school_id
                        WHERE candidate.school_id = ?
                          AND candidate.source_url = document.source_url AND candidate.previous_hash = document.content_hash
                          AND (document.effective_at IS NULL OR document.effective_at <= ?)
                          AND (document.expires_at IS NULL OR document.expires_at > ?)
                          AND NOT EXISTS (SELECT 1 FROM knowledge_document_versions successor
                                          WHERE successor.supersedes_document_id = document.id)
                          AND ((document.status = 'PUBLISHED' AND candidate.status IN ('PENDING','READY','INCOMPLETE')
                            AND
                        """ + LATEST_CANDIDATE + """
                          ) OR (document.status = 'SOURCE_WITHDRAWN' AND candidate.status = 'RESTORE_READY')
                            OR (document.status = 'SOURCE_WITHDRAWN' AND candidate.status = 'WITHDRAWN'
                            AND NOT EXISTS (SELECT 1 FROM knowledge_update_candidates restored
                                            WHERE restored.document_id = candidate.document_id
                                              AND restored.school_id = candidate.school_id AND restored.status = 'RESTORE_READY')))
                        ORDER BY candidate.detected_at DESC, candidate.id DESC LIMIT 100
                        """,
                (result, row) -> new KnowledgeUpdateCandidate(result.getLong("id"),
                        result.getLong("document_id"), result.getString("source_url"),
                        result.getString("current_title"), result.getString("detected_title"),
                        result.getString("detected_content"), result.getString("status"),
                        time(result.getTimestamp("detected_at"))), schoolId, now, now);
    }

    @Transactional
    public KnowledgeImportResponse apply(Long schoolId, Long candidateId, Long actorId) {
        var snapshot = findCandidate(schoolId, candidateId, false);
        if (!List.of("READY", "RESTORE_READY").contains(snapshot.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "INCOMPLETE".equals(snapshot.status())
                            ? "来源含未核读的图片或附件，请核读原件后通过资料修订；不能用文字预览覆盖已发布摘要"
                            : "此历史候选尚未核验提取完整性，请重新检查官网来源后再发布");
        }
        // All source decisions lock the document before touching its candidates.
        KnowledgeDocument previous = documents.findLockedByIdAndSchoolId(snapshot.documentId(), schoolId);
        CandidateData candidate = findCandidate(schoolId, candidateId, true);
        boolean restoring = "RESTORE_READY".equals(candidate.status());
        String expectedStatus = restoring ? SOURCE_WITHDRAWN : "PUBLISHED";
        if (!snapshot.equals(candidate)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "原资料已变化，请重新检查来源");
        }
        requireCandidateBase(previous, candidate, expectedStatus);
        String content = candidate.detectedContent() == null ? "" : normalize(candidate.detectedContent());
        String contentHash = sha256(content);
        Long withdrawal = restoring ? currentWithdrawal(schoolId, candidate.documentId()) : null;
        String expectedHash = restoring ? restorationHash(content, withdrawal) : contentHash;
        if (content.isBlank() || (restoring && withdrawal == null) || !Objects.equals(candidate.detectedHash(), expectedHash)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "来源候选正文校验失败，请重新检查来源");
        }
        if (restoring) documentService.restoreReviewedSource(schoolId, previous.getId(), actorId);
        KnowledgeImportResponse response = restoring && contentHash.equals(previous.getContentHash())
                ? new KnowledgeImportResponse(previous.getId(), 0, false, true)
                : publishRevision(schoolId, actorId, previous, candidate);
        int updated = jdbc.update("UPDATE knowledge_update_candidates SET status = "
                        + (restoring ? "'RESTORED'" : "'APPLIED'") + ", reviewed_by = ?, "
                        + "reviewed_at = CURRENT_TIMESTAMP WHERE id = ? AND school_id = ? AND status = ?",
                actorId, candidateId, schoolId, candidate.status());
        if (updated != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "更新候选已变化，请重新读取");
        if (restoring && jdbc.update("UPDATE knowledge_update_candidates SET status='SOURCE_RECOVERED', reviewed_by=?, "
                + "reviewed_at=CURRENT_TIMESTAMP WHERE id=? AND school_id=? AND status='WITHDRAWN'",
                actorId, withdrawal, schoolId) != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "官网撤销记录已变化，请重新核对");
        supersedeCandidates(previous, "");
        return response;
    }

    private KnowledgeImportResponse publishRevision(Long schoolId, Long actorId, KnowledgeDocument previous,
                                                     CandidateData candidate) {
        CreateKnowledgeDocumentRequest request = new CreateKnowledgeDocumentRequest();
        request.setSchoolId(schoolId);
        request.setTitle(candidate.detectedTitle());
        request.setCategory(previous.getCategory());
        request.setSourceDepartment(previous.getSourceDepartment());
        request.setSourceUrl(candidate.sourceUrl());
        request.setPublishedAt(previous.getPublishedAt());
        request.setEffectiveAt(previous.getEffectiveAt());
        request.setExpiresAt(previous.getExpiresAt());
        request.setContent(candidate.detectedContent());
        return documentService.revise(schoolId, previous.getId(), actorId, request);
    }

    @Transactional
    public void dismiss(Long schoolId, Long candidateId, Long actorId) {
        var snapshot = findCandidate(schoolId, candidateId, false);
        KnowledgeDocument document = documents.findLockedByIdAndSchoolId(snapshot.documentId(), schoolId);
        var candidate = findCandidate(schoolId, candidateId, true);
        if (!snapshot.equals(candidate)) throw new ResponseStatusException(HttpStatus.CONFLICT, "更新候选已变化，请重新读取");
        requireCandidateBase(document, candidate, "PUBLISHED");
        int updated = jdbc.update("UPDATE knowledge_update_candidates SET status = CASE WHEN status = 'READY' "
                        + "THEN 'DISMISSED' WHEN status = 'INCOMPLETE' THEN 'DISMISSED_PARTIAL' ELSE 'DISMISSED_UNVERIFIED' END, "
                        + "reviewed_by = ?, reviewed_at = CURRENT_TIMESTAMP "
                        + "WHERE id = ? AND school_id = ? AND status IN ('PENDING', 'READY', 'INCOMPLETE')",
                actorId, candidateId, schoolId);
        if (updated != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "更新候选不存在或已处理");
        supersedeCandidates(document, "");
    }

    private void requireCandidateBase(KnowledgeDocument document, CandidateData candidate, String status) {
        if (!activeSource(document) || !status.equals(document.getStatus())
                || !Objects.equals(candidate.previousHash(), document.getContentHash())
                || !Objects.equals(candidate.sourceUrl(), document.getSourceUrl())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "原资料已变化，请重新检查来源");
        }
    }

    private CandidateData findCandidate(Long schoolId, Long id, boolean lock) {
        List<CandidateData> rows = jdbc.query("""
                        SELECT document_id, source_url, detected_title, detected_content, previous_hash, detected_hash, status
                        FROM knowledge_update_candidates candidate
                        WHERE id = ? AND school_id = ?
                          AND (status = 'RESTORE_READY' OR (status IN ('PENDING','READY','INCOMPLETE') AND
                        """ + LATEST_CANDIDATE + "))"
                        + (lock ? " FOR UPDATE" : ""),
                (result, row) -> new CandidateData(result.getLong("document_id"),
                        result.getString("source_url"), result.getString("detected_title"),
                        result.getString("detected_content"), result.getString("previous_hash"),
                        result.getString("detected_hash"), result.getString("status")), id, schoolId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "更新候选已处理或被新版取代，请重新读取");
        return rows.get(0);
    }

    private String normalize(String content) {
        return content.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    private String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private LocalDateTime time(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    private record CandidateData(Long documentId, String sourceUrl, String detectedTitle,
                                 String detectedContent, String previousHash, String detectedHash, String status) {}
    private record ReviewedSnapshot(String hash, String restoredContent) {}
}
