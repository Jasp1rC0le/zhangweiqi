package com.campusai.knowledge.model;

import lombok.Data;
import com.campusai.knowledge.KnowledgeFreshness;

import java.time.LocalDateTime;

@Data
public class KnowledgeSearchResult {

    private Long chunkId;
    private Long documentId;
    private Integer chunkIndex;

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

    public KnowledgeFreshness.BusinessStatus getBusinessStatus() {
        return KnowledgeFreshness.businessStatus(effectiveAt, expiresAt, reviewedAt, KnowledgeFreshness.now());
    }

    public KnowledgeFreshness.ReviewStatus getReviewStatus() {
        return KnowledgeFreshness.reviewStatus(reviewedAt, reviewAfter, KnowledgeFreshness.now());
    }

    private String content;
    private Double score;
}