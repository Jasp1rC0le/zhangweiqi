package com.campusai.service;

import com.campusai.dto.CreateKnowledgeDocumentRequest;
import com.campusai.jobs.BackgroundJobRepository;
import com.campusai.knowledge.entity.KnowledgeDocument;
import com.campusai.knowledge.semantic.KnowledgeIndexListener;
import com.campusai.mapper.*;
import com.campusai.service.impl.KnowledgeDocumentServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Real MyBatis + Spring transaction + persistent queue, using synthetic isolated H2 rows only. */
@Timeout(15)
class KnowledgeReviewPersistenceTest {
    AnnotationConfigApplicationContext context;
    KnowledgeDocumentService service;
    JdbcTemplate jdbc;
    long id;
    static final LocalDateTime CHECKED = LocalDateTime.of(2026,10,1,9,0);
    static final LocalDateTime EXPIRES = LocalDateTime.of(2026,11,10,0,0);

    @BeforeEach void setup() {
        context = new AnnotationConfigApplicationContext(Config.class);
        service = context.getBean(KnowledgeDocumentService.class);
        jdbc = context.getBean(JdbcTemplate.class);
        var input = fresh(); input.setExpiresAt(EXPIRES);
        id=service.importDocument(input).documentId();
        jdbc.update("UPDATE background_jobs SET status='DONE'");
    }
    @AfterEach void close() { if(context!=null)context.close(); }
    CreateKnowledgeDocumentRequest fresh() {
        var r=new CreateKnowledgeDocumentRequest();r.setSchoolId(1L);r.setTitle("合成资料");r.setCategory("合成测试");
        r.setSourceUrl("https://school.example/policy");r.setContent("合成学校政策正文，不涉及真实用户。");return r;
    }
    CreateKnowledgeDocumentRequest revision() {
        var d=service.findOne(1L,id);var r=fresh();r.setContent(d.getRawContent());
        r.setPublishedAt(d.getPublishedAt());r.setEffectiveAt(d.getEffectiveAt());r.setExpiresAt(d.getExpiresAt());
        r.setExpectedRevisionTag(d.getRevisionTag());return r;
    }
    CreateKnowledgeDocumentRequest reviewed() {
        var r=revision();r.setReviewedAt(CHECKED);r.setReviewAfter(CHECKED.plusMonths(2));
        r.setReviewNote("已核读合成原件，原件未规定业务截止；旧日期属于本站复核安排。");return r;
    }
    int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class); }

    @Test void correctsLegacyExpiryWithFullAuditAndNewIndexGenerationWithoutRechunking() throws Exception {
        var old=service.findOne(1L,id);var r=reviewed();r.setExpiresAt(null);
        String reason="核读依据".repeat(250);r.setReviewNote(reason);
        var result=service.revise(1L,id,9L,r);
        assertThat(result.metadataUpdated()).isTrue();assertThat(result.documentId()).isEqualTo(id);
        var saved=service.findOne(1L,id);
        assertThat(saved.getExpiresAt()).isNull();assertThat(saved.getReviewNote()).isEqualTo(reason);
        assertThat(saved.getReviewAfter()).isEqualTo(CHECKED.plusMonths(2));
        assertThat(saved.getRevisionTag()).isNotEqualTo(old.getRevisionTag());
        assertThat(count("knowledge_documents")).isEqualTo(1);assertThat(count("knowledge_chunks")).isEqualTo(1);
        assertThat(count("knowledge_document_versions")).isEqualTo(1);assertThat(count("background_jobs")).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT status FROM background_jobs",String.class)).containsExactlyInAnyOrder("DONE","PENDING");
        var audit=new ObjectMapper().readTree(jdbc.queryForObject("SELECT review_details FROM knowledge_document_events",String.class));
        assertThat(audit.path("before").path("expiresAt").asText()).isEqualTo(EXPIRES.toString());
        assertThat(audit.path("after").path("expiresAt").isNull()).isTrue();
        assertThat(audit.path("after").path("reviewNote").asText()).isEqualTo(reason);
        assertThat(jdbc.queryForObject("SELECT actor_id FROM knowledge_document_events",Long.class)).isEqualTo(9L);
        r.setExpectedRevisionTag(saved.getRevisionTag());
        assertThat(service.revise(1L,id,9L,r).duplicate()).isTrue();
        assertThat(count("background_jobs")).isEqualTo(2);assertThat(count("knowledge_document_events")).isEqualTo(1);
    }
    @Test void oldClientMetadataEditPreservesReviewAndAnOmittedExpiry() {
        service.revise(1L,id,9L,reviewed());var old=service.findOne(1L,id);
        var r=fresh();r.setPublishedAt(CHECKED.minusYears(1));
        assertThat(service.revise(1L,id,9L,r).metadataUpdated()).isTrue();
        var saved=service.findOne(1L,id);
        assertThat(saved.getReviewedAt()).isEqualTo(old.getReviewedAt());assertThat(saved.getReviewAfter()).isEqualTo(old.getReviewAfter());
        assertThat(saved.getReviewNote()).isEqualTo(old.getReviewNote());assertThat(saved.getExpiresAt()).isEqualTo(EXPIRES);
    }
    @Test void requiresCurrentVersionAndExplicitReasonForReviewOrExpiryRemoval() {
        var r=reviewed();r.setExpectedRevisionTag(null);
        assertThatThrownBy(()->service.revise(1L,id,9L,r)).hasMessageContaining("重新读取版本");
        r.setExpectedRevisionTag(service.findOne(1L,id).getRevisionTag());r.setReviewNote(" ");
        assertThatThrownBy(()->service.revise(1L,id,9L,r)).hasMessageContaining("核读依据");
        var clear=revision();clear.setExpiresAt(null);
        assertThatThrownBy(()->service.revise(1L,id,9L,clear)).hasMessageContaining("核读依据");
        assertThat(service.findOne(1L,id).getExpiresAt()).isEqualTo(EXPIRES);assertThat(count("knowledge_document_events")).isZero();
    }
    @Test void staleReviewTokenCannotOverwriteAConcurrentReviewEvenWithinTheSameSecond() {
        var first=reviewed();var stale=reviewed();service.revise(1L,id,9L,first);
        stale.setReviewNote("另一位核读者的旧预览");
        assertThatThrownBy(()->service.revise(1L,id,10L,stale)).hasMessageContaining("预览后更新");
        assertThat(count("knowledge_document_events")).isEqualTo(1);
    }
    @Test void concurrentReviewersCommitExactlyOneRevisionAndOneAudit() throws Exception {
        var left=reviewed();var right=reviewed();right.setReviewNote("第二位核读者的依据");
        var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->{start.await();try{service.revise(1L,id,9L,left);return "saved";}catch(org.springframework.web.server.ResponseStatusException e){return e.getStatusCode().toString();}});
            var b=pool.submit(()->{start.await();try{service.revise(1L,id,10L,right);return "saved";}catch(org.springframework.web.server.ResponseStatusException e){return e.getStatusCode().toString();}});
            start.countDown();assertThat(java.util.List.of(a.get(5,TimeUnit.SECONDS),b.get(5,TimeUnit.SECONDS))).containsExactlyInAnyOrder("saved","409 CONFLICT");
            assertThat(count("knowledge_document_events")).isEqualTo(1);assertThat(count("background_jobs")).isEqualTo(2);
        } finally {pool.shutdownNow();}
    }
    @Test void bodyChangeDoesNotInheritReviewAndCopiedOldReviewIsRejected() {
        service.revise(1L,id,9L,reviewed());var old=service.findOne(1L,id);
        var stale=revision();stale.setContent("改过的合成正文");stale.setReviewedAt(old.getReviewedAt());
        stale.setReviewAfter(old.getReviewAfter());stale.setReviewNote(old.getReviewNote());
        assertThatThrownBy(()->service.revise(1L,id,9L,stale)).hasMessageContaining("正文已变化");
        var legacy=revision();legacy.setContent("改过的合成正文");
        var result=service.revise(1L,id,9L,legacy);var next=service.findOne(1L,result.documentId());
        assertThat(next.getReviewedAt()).isNull();assertThat(next.getReviewAfter()).isNull();assertThat(next.getReviewNote()).isNull();
        assertThat(service.findOne(1L,id).getStatus()).isEqualTo("ARCHIVED");
        assertThat(service.findOne(1L,id).getReviewedAt()).isEqualTo(CHECKED);
    }
    @Test void auditFailureRollsBackDateCorrection() {
        var r=reviewed();r.setExpiresAt(null);jdbc.execute("DROP TABLE knowledge_document_events");
        assertThatThrownBy(()->service.revise(1L,id,9L,r)).isInstanceOf(RuntimeException.class);
        var saved=service.findOne(1L,id);assertThat(saved.getExpiresAt()).isEqualTo(EXPIRES);assertThat(saved.getReviewedAt()).isNull();
        assertThat(count("background_jobs")).isEqualTo(1);
    }
    @Test void beforeCommitQueueFailureRollsBackBothReviewAndAudit() {
        var r=reviewed();r.setExpiresAt(null);jdbc.execute("DROP TABLE background_jobs");
        assertThatThrownBy(()->service.revise(1L,id,9L,r)).isInstanceOf(RuntimeException.class);
        var saved=service.findOne(1L,id);assertThat(saved.getExpiresAt()).isEqualTo(EXPIRES);assertThat(saved.getReviewedAt()).isNull();
        assertThat(count("knowledge_document_events")).isZero();
    }
    @Test void newReviewDoesNotCollideWithAnOldRunningIndexJob() {
        jdbc.update("UPDATE background_jobs SET status='RUNNING'");service.revise(1L,id,9L,reviewed());
        assertThat(count("background_jobs")).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT status FROM background_jobs",String.class)).containsExactlyInAnyOrder("RUNNING","PENDING");
    }
    @Test void validatesReviewRangeFutureTimeAndEvidenceLengthBeforeWriting() {
        for (int scenario=0;scenario<3;scenario++) {
            var r=reviewed();
            if(scenario==0)r.setReviewAfter(CHECKED.minusDays(1));
            if(scenario==1){r.setReviewedAt(LocalDateTime.of(2099,1,1,0,0));r.setReviewAfter(null);}
            if(scenario==2)r.setReviewNote("证".repeat(1001));
            assertThatThrownBy(()->service.revise(1L,id,9L,r)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
        assertThat(count("knowledge_document_events")).isZero();
    }
    @Test void requestPresenceCannotBeForgedAndNullDiffersFromOmitted() throws Exception {
        var mapper=tools.jackson.databind.json.JsonMapper.builder().build();
        var omitted=mapper.readValue("{}",CreateKnowledgeDocumentRequest.class);assertThat(omitted.hasReviewFields()).isFalse();
        var cleared=mapper.readValue("{\"reviewedAt\":null,\"reviewedAtProvided\":false,\"expiresAt\":null}",CreateKnowledgeDocumentRequest.class);
        assertThat(cleared.isReviewedAtProvided()).isTrue();assertThat(cleared.hasReviewFields()).isTrue();assertThat(cleared.isExpiresAtProvided()).isTrue();
        assertThat(mapper.writeValueAsString(cleared)).doesNotContain("Provided");
    }
    @Test void reviewedImportsRequireAnActorAndCannotSilentlyChangeAnExistingReview() {
        var r=fresh();r.setTitle("新的合成资料");r.setSourceUrl("https://school.example/another");r.setContent("新合成资料正文");
        r.setReviewedAt(CHECKED);r.setReviewAfter(CHECKED.plusDays(20));r.setReviewNote("核读原件未见截止日期");
        assertThatThrownBy(()->service.importDocument(r)).hasMessageContaining("已登录管理员");
        var added=service.importDocument(r,9L);assertThat(service.findOne(1L,added.documentId()).getReviewedAt()).isEqualTo(CHECKED);
        r.setReviewAfter(CHECKED.plusDays(21));
        assertThatThrownBy(()->service.importDocument(r,9L)).hasMessageContaining("资料修订");
    }

    @Configuration @EnableTransactionManagement
    static class Config {
        @Bean DataSource dataSource() {
            var source=new DriverManagerDataSource("jdbc:h2:mem:review_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
            var j=new JdbcTemplate(source);
            j.execute("CREATE TABLE knowledge_documents(id BIGINT AUTO_INCREMENT PRIMARY KEY,school_id BIGINT,title VARCHAR(200),category VARCHAR(50),source_department VARCHAR(100),source_url VARCHAR(1000),published_at TIMESTAMP,effective_at TIMESTAMP,expires_at TIMESTAMP,reviewed_at TIMESTAMP,review_after TIMESTAMP,review_note VARCHAR(1000),status VARCHAR(20),content_hash VARCHAR(64),raw_content CLOB,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(school_id,content_hash))");
            j.execute("CREATE TABLE knowledge_document_events(id BIGINT AUTO_INCREMENT PRIMARY KEY,document_id BIGINT,actor_id BIGINT,old_status VARCHAR(20),new_status VARCHAR(20),note VARCHAR(500),review_details CLOB)");
            j.execute("CREATE TABLE knowledge_document_versions(document_id BIGINT PRIMARY KEY,root_document_id BIGINT,version_number INT,supersedes_document_id BIGINT)");
            j.execute("CREATE TABLE knowledge_chunks(id BIGINT AUTO_INCREMENT PRIMARY KEY,document_id BIGINT,chunk_index INT,content CLOB,char_count INT,token_count INT)");
            j.execute("CREATE TABLE background_jobs(id BIGINT AUTO_INCREMENT PRIMARY KEY,school_id BIGINT,job_type VARCHAR(50),ref_id BIGINT,dedupe_key VARCHAR(191),status VARCHAR(20) DEFAULT 'PENDING',attempt_count INT DEFAULT 0,available_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,last_error VARCHAR(500),UNIQUE(job_type,dedupe_key))");
            return source;
        }
        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }
        @Bean PlatformTransactionManager transactionManager(DataSource source) { return new DataSourceTransactionManager(source); }
        @Bean SqlSessionTemplate session(DataSource source) throws Exception {
            var factory=new SqlSessionFactoryBean();factory.setDataSource(source);
            var config=new org.apache.ibatis.session.Configuration();config.setMapUnderscoreToCamelCase(true);
            config.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
            config.addMapper(KnowledgeDocumentVersionMapper.class);config.addMapper(KnowledgeDocumentEventMapper.class);
            factory.setConfiguration(config);factory.setMapperLocations(new ClassPathResource("mapper/KnowledgeDocumentMapper.xml"),new ClassPathResource("mapper/KnowledgeChunkMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }
        @Bean KnowledgeDocumentMapper documents(SqlSessionTemplate s) { return s.getMapper(KnowledgeDocumentMapper.class); }
        @Bean KnowledgeDocumentService documentService(SqlSessionTemplate s,KnowledgeDocumentMapper d,ApplicationEventPublisher e) {
            return new KnowledgeDocumentServiceImpl(d,s.getMapper(KnowledgeChunkMapper.class),s.getMapper(KnowledgeDocumentEventMapper.class),s.getMapper(KnowledgeDocumentVersionMapper.class),e);
        }
        @Bean BackgroundJobRepository jobs(JdbcTemplate j) { return new BackgroundJobRepository(j); }
        @Bean KnowledgeIndexListener indexes(BackgroundJobRepository j,KnowledgeDocumentMapper d) { return new KnowledgeIndexListener(j,d); }
    }
}
