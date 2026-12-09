package com.campusai.knowledge;

import com.campusai.dto.KnowledgeSourceResponse;
import com.campusai.knowledge.model.CitationSourceResult;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.assertj.core.api.Assertions.assertThat;
import static com.campusai.knowledge.KnowledgeFreshness.*;

class KnowledgeFreshnessTest {
    private final LocalDateTime now = LocalDateTime.of(2026, 11, 13, 12, 0);

    @Test void deadlinesAreExclusiveAndIndependent() {
        assertThat(reviewStatus(now.minusDays(1), now, now)).isEqualTo(ReviewStatus.DUE);
        assertThat(businessStatus(null, null, now.minusDays(1), now)).isEqualTo(BusinessStatus.ACTIVE);
        assertThat(businessStatus(now.plusSeconds(1), null, now.minusDays(1), now))
                .isEqualTo(BusinessStatus.NOT_YET_EFFECTIVE);
        assertThat(businessStatus(now, now, now.minusDays(1), now)).isEqualTo(BusinessStatus.EXPIRED);
        assertThat(businessStatus(null, now, null, now)).isEqualTo(BusinessStatus.EXPIRY_UNVERIFIED);
        assertThat(reviewStatus(now.plusSeconds(1), null, now)).isEqualTo(ReviewStatus.UNREVIEWED);
        assertThat(reviewStatus(now, null, now)).isEqualTo(ReviewStatus.CURRENT);
    }

    @Test void currentAndHistoricalSourcesRetainTheActualReviewEvidenceAndDates() {
        var row = new KnowledgeSearchResult();
        row.setPublishedAt(now.minusYears(3));
        row.setEffectiveAt(now.minusYears(3));
        row.setExpiresAt(now.plusMonths(1));
        row.setReviewedAt(now.minusDays(1));
        row.setReviewAfter(now.plusDays(6));
        row.setReviewNote("只核读公开缓存原文；原站访问403，未核实当前字节");
        row.setDocumentStatus("PUBLISHED");
        var response = KnowledgeSourceResponse.from(row);
        assertThat(response.getPublishedAt()).isEqualTo(row.getPublishedAt());
        assertThat(response.getEffectiveAt()).isEqualTo(row.getEffectiveAt());
        assertThat(response.getExpiresAt()).isEqualTo(row.getExpiresAt());
        assertThat(response.getReviewedAt()).isEqualTo(row.getReviewedAt());
        assertThat(response.getReviewAfter()).isEqualTo(row.getReviewAfter());
        assertThat(response.getReviewNote()).isEqualTo(row.getReviewNote());
        var historical = new CitationSourceResult();
        historical.setDocumentStatus("ARCHIVED");
        historical.setExpiresAt(now.minusDays(1));
        historical.setReviewNote(row.getReviewNote());
        var citation = KnowledgeSourceResponse.from(historical);
        assertThat(citation.getDocumentStatus()).isEqualTo("ARCHIVED");
        assertThat(citation.getReviewNote()).isEqualTo(row.getReviewNote());
        assertThat(citation.getExpiresAt()).isEqualTo(historical.getExpiresAt());
        assertThat(citation.getReviewedAt()).isNull();
    }
}
