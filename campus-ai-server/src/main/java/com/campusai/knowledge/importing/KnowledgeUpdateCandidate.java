package com.campusai.knowledge.importing;

import java.time.LocalDateTime;

public record KnowledgeUpdateCandidate(Long id, Long documentId, String sourceUrl,
                                       String currentTitle, String detectedTitle,
                                       String detectedContent, String status,
                                       LocalDateTime detectedAt, boolean canApply, String reviewHint) {
    public KnowledgeUpdateCandidate(Long id, Long documentId, String sourceUrl, String currentTitle,
            String detectedTitle, String detectedContent, String status, LocalDateTime detectedAt) {
        this(id, documentId, sourceUrl, currentTitle, detectedTitle, detectedContent, status, detectedAt,
                "READY".equals(status) || "RESTORE_READY".equals(status),
                switch (status) {
                    case "INCOMPLETE" -> "图片或附件尚未核读，请核读原件后修订资料；不会覆盖已发布摘要。";
                    case "PENDING" -> "历史候选尚未核验提取完整性，请重新检查官网来源。";
                    case "WITHDRAWN" -> "官网明确撤销了此页面。旧正文已暂停引用，可重新检查来源。";
                    case "RESTORE_READY" -> "官网已返回完整正文。核对后可恢复引用。";
                    default -> null;
                });
    }
}
