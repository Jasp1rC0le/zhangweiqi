package com.campusai.knowledge;

import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class CampusQuestionSuggestions {
    private static final int RECENT_DAYS = 60;
    private static final int MAX_PUBLICATIONS = 24;
    private static final Pattern PRIVATE_TITLE = Pattern.compile("名单|学号|个人电话|(?<!\\d)1\\d{10}(?!\\d)");
    private final JdbcTemplate jdbc;

    public CampusQuestionSuggestions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Publication(String title, String category, LocalDateTime publishedAt, LocalDateTime availableUntil) {}

    public List<Publication> forSchool(Long schoolId) {
        return forSchool(schoolId, KnowledgeFreshness.now());
    }

    List<Publication> forSchool(Long schoolId, LocalDateTime now) {
        return jdbc.query("""
                SELECT d.title, d.category, d.published_at, d.expires_at, d.review_after
                FROM knowledge_documents d
                WHERE d.school_id=? AND d.status='PUBLISHED'
                  AND d.published_at>? AND d.published_at<=?
                  AND d.reviewed_at<=?
                  AND (d.effective_at IS NULL OR d.effective_at<=?)
                  AND (d.expires_at IS NULL OR d.expires_at>?)
                  AND (d.review_after IS NULL OR d.review_after>?)
                  AND LOWER(d.source_url) LIKE 'https://%'
                  AND d.title NOT LIKE '%名单%' AND d.title NOT LIKE '%学号%' AND d.title NOT LIKE '%个人电话%'
                  AND NOT EXISTS (SELECT 1 FROM knowledge_document_versions v WHERE v.supersedes_document_id=d.id)
                  AND EXISTS (SELECT 1 FROM knowledge_chunks c WHERE c.document_id=d.id)
                ORDER BY d.published_at DESC,d.id DESC
                LIMIT ?
                """, (row, index) -> {
            LocalDateTime published = row.getObject("published_at", LocalDateTime.class);
            LocalDateTime until = earlier(published.plusDays(RECENT_DAYS), row.getObject("expires_at", LocalDateTime.class));
            until = earlier(until, row.getObject("review_after", LocalDateTime.class));
            return new Publication(row.getString("title"), row.getString("category"), published, until);
        }, schoolId, now.minusDays(RECENT_DAYS), now, now, now, now, now, MAX_PUBLICATIONS)
                .stream().filter(item -> !PRIVATE_TITLE.matcher(item.title()).find()).toList();
    }

    private static LocalDateTime earlier(LocalDateTime first, LocalDateTime second) {
        return second != null && second.isBefore(first) ? second : first;
    }
}
