package com.campusai.service;

import com.campusai.dto.KnowledgeSourceResponse;
import com.campusai.mapper.AiMessageCitationMapper;
import com.campusai.mapper.KnowledgeChunkMapper;
import com.campusai.mapper.KnowledgeEmbeddingMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.LocalDateTime;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static com.campusai.knowledge.KnowledgeFreshness.*;

@Timeout(10)
class KnowledgeFreshnessReadPersistenceTest {
    JdbcTemplate jdbc;
    SqlSession session;
    final LocalDateTime past = LocalDateTime.of(2000, 1, 1, 0, 0);
    final LocalDateTime future = LocalDateTime.of(2099, 1, 1, 0, 0);

    @BeforeEach void setup() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:freshness_" + java.util.UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("create table knowledge_documents(id bigint primary key,school_id bigint,status varchar(20),title varchar(100),category varchar(100),source_department varchar(100),source_url varchar(200),published_at timestamp,effective_at timestamp,expires_at timestamp,reviewed_at timestamp,review_after timestamp,review_note varchar(1000))");
        jdbc.execute("create table knowledge_chunks(id bigint primary key,document_id bigint,chunk_index int default 0,content varchar(2000))");
        jdbc.execute("create table ai_messages(id bigint primary key,conversation_id bigint)");
        jdbc.execute("create table ai_message_citations(message_id bigint,chunk_id bigint,citation_index int)");
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        for (String name : List.of("KnowledgeChunkMapper", "KnowledgeEmbeddingMapper", "AiMessageCitationMapper")) {
            String resource = "mapper/" + name + ".xml";
            try (var xml = new ClassPathResource(resource).getInputStream()) {
                new XMLMapperBuilder(xml, config, resource, config.getSqlFragments()).parse();
            }
        }
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
    }

    @AfterEach void close() { if (session != null) session.close(); if (jdbc != null) jdbc.execute("SHUTDOWN"); }

    private void insert(long id, long school, String status, LocalDateTime effective, LocalDateTime expiry, boolean reviewed) {
        jdbc.update("insert into knowledge_documents values(?,?,?,?,?,?,?,?,?,?,?,?,?)", id, school, status,
                "图书馆服务指南", "图书馆", "图书馆", "https://school.example/library/" + id,
                past, effective, expiry, reviewed ? past : null, past.plusDays(1), "缓存原文核读，非原站当前字节");
        jdbc.update("insert into knowledge_chunks(id,document_id,chunk_index,content) values(?,?,0,?)", id, id, "图书馆开放时间08:00—22:00");
    }

    @Test void overdueReviewIsSearchableButExpiredFutureArchivedAndOtherSchoolAreExcluded() {
        insert(1, 1, "PUBLISHED", past, null, true);
        insert(2, 1, "PUBLISHED", past, past, true);
        insert(3, 1, "PUBLISHED", future, null, true);
        insert(4, 1, "ARCHIVED", past, null, true);
        insert(5, 2, "PUBLISHED", past, null, true);
        insert(6, 1, "PUBLISHED", past, past, false);
        var keyword = session.getMapper(KnowledgeChunkMapper.class)
                .searchPublishedByTerms(1L, "图书馆", List.of("图书馆"), 20);
        var semantic = session.getMapper(KnowledgeEmbeddingMapper.class)
                .findActiveChunksByIds(1L, List.of(1L, 2L, 3L, 4L, 5L, 6L));
        for (var rows : List.of(keyword, semantic)) {
            assertThat(rows).extracting(row -> row.getDocumentId()).containsExactly(1L);
            var result = rows.get(0);
            assertThat(result.getBusinessStatus()).isEqualTo(BusinessStatus.ACTIVE);
            assertThat(result.getReviewStatus()).isEqualTo(ReviewStatus.DUE);
            assertThat(result.getEffectiveAt()).isEqualTo(past);
            assertThat(result.getReviewNote()).contains("缓存原文");
            assertThat(result.getDocumentStatus()).isEqualTo("PUBLISHED");
        }
    }

    @Test void historicalCitationUsesCurrentDocumentStateAndKeepsConversationBoundary() {
        insert(1, 1, "ARCHIVED", past, past, false);
        jdbc.update("insert into ai_messages values(10,100),(11,101)");
        jdbc.update("insert into ai_message_citations values(10,1,1),(11,1,1)");
        var rows = session.getMapper(AiMessageCitationMapper.class).findAllByConversationId(100L);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getMessageId()).isEqualTo(10);
        var response = KnowledgeSourceResponse.from(rows.get(0));
        assertThat(response.getDocumentStatus()).isEqualTo("ARCHIVED");
        assertThat(response.getBusinessStatus()).isEqualTo(BusinessStatus.EXPIRY_UNVERIFIED);
        assertThat(response.getReviewStatus()).isEqualTo(ReviewStatus.UNREVIEWED);
        assertThat(response.getExpiresAt()).isEqualTo(past);
        assertThat(response.getReviewNote()).contains("缓存原文");
        assertThat(session.getMapper(AiMessageCitationMapper.class).findAllByConversationId(999L)).isEmpty();
    }
}
