package com.campusai.knowledge;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

class CampusQuestionSuggestionsTest {
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
    private final LocalDateTime now = LocalDateTime.parse("2026-11-28T13:00:00");

    @Test
    void suggestionsOnlyIncludeRecentIndexedAndReviewedPublicationsInTheirSchool() {
        jdbc.execute("""
                CREATE TABLE knowledge_documents(id BIGINT PRIMARY KEY,school_id BIGINT,title VARCHAR(200),
                    category VARCHAR(30),status VARCHAR(30),source_url VARCHAR(200),published_at TIMESTAMP,
                    reviewed_at TIMESTAMP,effective_at TIMESTAMP,expires_at TIMESTAMP,review_after TIMESTAMP)
                """);
        jdbc.execute("CREATE TABLE knowledge_document_versions(supersedes_document_id BIGINT)");
        jdbc.execute("CREATE TABLE knowledge_chunks(document_id BIGINT)");
        insert(1, 1, "图书馆座位预约新规：周末开放办法", now.minusDays(2));
        insert(2, 1, "冬季暖气报修办法", now.minusDays(4));
        insert(3, 1, "往年报名流程", now.minusDays(61));
        insert(4, 1, "暂未入库的发布", now.minusDays(1));
        insert(5, 2, "另一学校公告", now.minusDays(1));
        insert(6, 1, "尚未核读公告", now.minusDays(1));
        insert(7, 1, "过期通知", now.minusDays(1));
        insert(8, 1, "已有新版的公告", now.minusDays(1));
        insert(9, 1, "班级名单公示", now.minusDays(1));
        insert(10, 1, "暂停引用的公告", now.minusDays(1));
        insert(11, 1, "下周才生效的公告", now.minusDays(1));
        insert(12, 1, "待复核的公告", now.minusDays(1));
        jdbc.update("DELETE FROM knowledge_chunks WHERE document_id=4");
        jdbc.update("UPDATE knowledge_documents SET reviewed_at=NULL WHERE id=6");
        jdbc.update("UPDATE knowledge_documents SET expires_at=? WHERE id=7", now);
        jdbc.update("INSERT INTO knowledge_document_versions VALUES(8)");
        jdbc.update("UPDATE knowledge_documents SET status='SOURCE_WITHDRAWN' WHERE id=10");
        jdbc.update("UPDATE knowledge_documents SET effective_at=? WHERE id=11", now.plusDays(1));
        jdbc.update("UPDATE knowledge_documents SET review_after=? WHERE id=12", now);
        jdbc.update("UPDATE knowledge_documents SET review_after=? WHERE id=1", now.plusMinutes(2));

        var suggestions = new CampusQuestionSuggestions(jdbc);
        var published = suggestions.forSchool(1L, now);
        assertThat(published).extracting(CampusQuestionSuggestions.Publication::title)
                .containsExactly("图书馆座位预约新规：周末开放办法", "冬季暖气报修办法");
        assertThat(published.get(0).availableUntil()).isEqualTo(now.plusMinutes(2));
        assertThat(suggestions.forSchool(1L, now.plusMinutes(2))).extracting(CampusQuestionSuggestions.Publication::title)
                .containsExactly("冬季暖气报修办法");
        assertThat(suggestions.forSchool(2L, now)).extracting(CampusQuestionSuggestions.Publication::title)
                .isEqualTo(List.of("另一学校公告"));
    }

    private void insert(long id, long school, String title, LocalDateTime published) {
        jdbc.update("INSERT INTO knowledge_documents VALUES(?,?,?,'校园事务','PUBLISHED','https://school.example/notice',?,?,NULL,NULL,NULL)",
                id, school, title, published, now.minusHours(1));
        jdbc.update("INSERT INTO knowledge_chunks VALUES(?)", id);
    }
}
