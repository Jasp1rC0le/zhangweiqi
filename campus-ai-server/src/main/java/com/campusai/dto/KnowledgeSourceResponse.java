package com.campusai.dto;

import com.campusai.knowledge.model.CitationSourceResult;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import lombok.AllArgsConstructor;
import com.campusai.knowledge.KnowledgeFreshness;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
public class KnowledgeSourceResponse {

    private Long chunkId;
    private Long documentId;

    private String title;
    private String category;
    private String sourceDepartment;
    private String sourceUrl;

    private LocalDateTime publishedAt;
    private LocalDateTime effectiveAt;
    private LocalDateTime expiresAt;
    private LocalDateTime reviewedAt;
    private LocalDateTime reviewAfter;
    private String reviewNote;
    private String documentStatus;

    // Retain the old construction contract for callers without review metadata.
    public KnowledgeSourceResponse(Long chunkId, Long documentId, String title, String category,
                                   String sourceDepartment, String sourceUrl, LocalDateTime publishedAt) {
        this(chunkId, documentId, title, category, sourceDepartment, sourceUrl, publishedAt,
                null, null, null, null, null, null);
    }

    public KnowledgeFreshness.BusinessStatus getBusinessStatus() {
        return KnowledgeFreshness.businessStatus(effectiveAt, expiresAt, reviewedAt, KnowledgeFreshness.now());
    }

    public KnowledgeFreshness.ReviewStatus getReviewStatus() {
        return KnowledgeFreshness.reviewStatus(reviewedAt, reviewAfter, KnowledgeFreshness.now());
    }

    public static KnowledgeSourceResponse from(
            KnowledgeSearchResult result) {

        return new KnowledgeSourceResponse(
                result.getChunkId(),
                result.getDocumentId(),
                result.getTitle(),
                result.getCategory(),
                result.getSourceDepartment(),
                result.getSourceUrl(),
                result.getPublishedAt(),
                result.getEffectiveAt(),
                result.getExpiresAt(),
                result.getReviewedAt(),
                result.getReviewAfter(),
                result.getReviewNote(),
                result.getDocumentStatus()
        );
    }

    public static KnowledgeSourceResponse from(
            CitationSourceResult result) {

        return new KnowledgeSourceResponse(
                result.getChunkId(),
                result.getDocumentId(),
                result.getTitle(),
                result.getCategory(),
                result.getSourceDepartment(),
                result.getSourceUrl(),
                result.getPublishedAt(),
                result.getEffectiveAt(),
                result.getExpiresAt(),
                result.getReviewedAt(),
                result.getReviewAfter(),
                result.getReviewNote(),
                result.getDocumentStatus()
        );
    }
}