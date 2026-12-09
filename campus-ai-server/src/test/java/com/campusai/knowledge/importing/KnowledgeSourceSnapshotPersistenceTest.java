package com.campusai.knowledge.importing;

import com.campusai.dto.KnowledgeImportPreview;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.mapper.KnowledgeChunkMapper;
import com.campusai.mapper.KnowledgeDocumentMapper;
import com.campusai.mapper.KnowledgeEmbeddingMapper;
import com.campusai.service.KnowledgeDocumentService;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.core.io.ClassPathResource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** Executes the actual snapshot-selection/upsert SQL in an isolated database; no website requests. */
@Timeout(10)
class KnowledgeSourceSnapshotPersistenceTest {
    JdbcTemplate jdbc;
    KnowledgeImportPreviewService previews;
    KnowledgeSourceRefreshService service;
    KnowledgeChunkMapper chunks;
    KnowledgeEmbeddingMapper embeddings;
    String url = "https://www.tsguas.edu.cn/notice.html";

    @BeforeEach void setup() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:source_snapshot_" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE knowledge_documents(id BIGINT PRIMARY KEY, school_id BIGINT, "
                + "status VARCHAR(24), source_url VARCHAR(1000), content_hash CHAR(64), title VARCHAR(200), "
                + "category VARCHAR(50), source_department VARCHAR(100), published_at TIMESTAMP, effective_at TIMESTAMP, "
                + "expires_at TIMESTAMP, reviewed_at TIMESTAMP, review_after TIMESTAMP, review_note VARCHAR(1000))");
        jdbc.execute("CREATE TABLE knowledge_document_versions(document_id BIGINT PRIMARY KEY, root_document_id BIGINT, supersedes_document_id BIGINT)");
        jdbc.execute("CREATE TABLE knowledge_chunks(id BIGINT PRIMARY KEY, document_id BIGINT, chunk_index INT DEFAULT 0, content CLOB)");
        jdbc.execute("CREATE TABLE knowledge_update_candidates(id BIGINT AUTO_INCREMENT PRIMARY KEY, school_id BIGINT, "
                + "document_id BIGINT, source_url VARCHAR(1000), detected_title VARCHAR(200), detected_content CLOB, "
                + "previous_hash CHAR(64), detected_hash CHAR(64), status VARCHAR(20) DEFAULT 'PENDING', "
                + "detected_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, reviewed_by BIGINT, reviewed_at TIMESTAMP, "
                + "UNIQUE(document_id, detected_hash))");
        insertDocument(11, 7, url, "人工整理摘要");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        var config = new org.apache.ibatis.session.Configuration();
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        factory.setConfiguration(config);
        factory.setMapperLocations(new ClassPathResource("mapper/KnowledgeDocumentMapper.xml"),
                new ClassPathResource("mapper/KnowledgeChunkMapper.xml"), new ClassPathResource("mapper/KnowledgeEmbeddingMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        var documents = session.getMapper(KnowledgeDocumentMapper.class);
        chunks = session.getMapper(KnowledgeChunkMapper.class);
        embeddings = session.getMapper(KnowledgeEmbeddingMapper.class);
        previews = mock(KnowledgeImportPreviewService.class);
        var revisions = mock(KnowledgeDocumentService.class);
        doAnswer(call -> {
            assertThat(documents.updateStatus(call.getArgument(1), call.getArgument(0),
                    "SOURCE_WITHDRAWN", "PUBLISHED")).isEqualTo(1);
            return null;
        }).when(revisions).restoreReviewedSource(anyLong(), anyLong(), anyLong());
        var transactions = new DataSourceTransactionManager(source);
        var proxy = new ProxyFactory(new KnowledgeSourceRefreshService(previews, documents, revisions, jdbc, transactions));
        proxy.setProxyTargetClass(true);
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(transactions);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(interceptor);
        service = (KnowledgeSourceRefreshService) proxy.getProxy();
    }

    @AfterEach void close() { jdbc.execute("SHUTDOWN"); }

    @Test void withdrawalHidesAllCurrentCopiesOfTheExactSourceAndPreservesOtherDocuments() throws Exception {
        insertDocument(12, 7, url, "同来源摘要");
        insertDocument(13, 7, "https://www.tsguas.edu.cn/current.html", "另一份来源摘要");
        insertDocument(21, 8, url, "其他学校摘要");
        for (int id : List.of(11, 12, 13, 21))
            jdbc.update("INSERT INTO knowledge_chunks(id, document_id, chunk_index, content) VALUES(?,?,0,'合成学位办理事项')", id, id);
        var terms = List.of("学位");
        assertThat(chunks.searchPublishedByTerms(7L, "学位", terms, 10)).hasSize(3);
        reviewed(11, 7, url, "较早的候选正文", "READY", "2026-10-11 13:00:00");
        long stale = jdbc.queryForObject("SELECT id FROM knowledge_update_candidates WHERE status='READY'", Long.class);
        withdrawn();
        service.check(7L, 11L);
        assertThat(status(11)).isEqualTo("SOURCE_WITHDRAWN");
        assertThat(status(12)).isEqualTo("SOURCE_WITHDRAWN");
        assertThat(status(13)).isEqualTo("PUBLISHED");
        assertThat(status(21)).isEqualTo("PUBLISHED");
        assertThat(chunks.searchPublishedByTerms(7L, "学位", terms, 10))
                .extracting(KnowledgeSearchResult::getDocumentId).containsExactly(13L);
        assertThat(embeddings.findActiveChunksByIds(7L, List.of(11L, 12L, 13L, 21L)))
                .extracting(KnowledgeSearchResult::getDocumentId).containsExactly(13L);
        assertThat(service.pending(7L)).extracting(KnowledgeUpdateCandidate::status)
                .containsExactly("WITHDRAWN", "WITHDRAWN");
        assertThatThrownBy(() -> service.apply(7L, stale, 3L)).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_chunks", Integer.class)).isEqualTo(4);
    }

    @Test void restorationNeedsEditorialApprovalAndANewerWithdrawalInvalidatesAnOlderPreview() throws Exception {
        withdrawn();
        service.check(7L, 11L);
        fetch(url, "人工整理摘要");
        service.check(7L, 11L);
        var earlier = service.pending(7L).get(0);
        assertThat(earlier.status()).isEqualTo("RESTORE_READY");
        assertThat(status(11)).isEqualTo("SOURCE_WITHDRAWN");
        withdrawn();
        service.check(7L, 11L);
        assertThatThrownBy(() -> service.apply(7L, earlier.id(), 3L)).isInstanceOf(ResponseStatusException.class);
        fetch(url, "本次恢复期间随后更新的旧候选");
        service.check(7L, 11L);
        var superseded = service.pending(7L).get(0);
        fetch(url, "人工整理摘要");
        service.check(7L, 11L);
        var latest = service.pending(7L);
        assertThat(latest).hasSize(1);
        var restored = latest.get(0);
        assertThat(restored.id()).isNotEqualTo(earlier.id());
        assertThatThrownBy(() -> service.apply(7L, superseded.id(), 3L)).isInstanceOf(ResponseStatusException.class);
        assertThat(service.apply(7L, restored.id(), 3L).documentId()).isEqualTo(11L);
        assertThat(status(11)).isEqualTo("PUBLISHED");
        service.check(7L, 11L);
        assertThat(service.pending(7L)).isEmpty();
    }

    @Test void timeoutOrAnHttpErrorDoesNotWithdrawPreviouslyReviewedContent() {
        for (HttpStatus response : List.of(HttpStatus.GATEWAY_TIMEOUT, HttpStatus.NOT_FOUND, HttpStatus.GONE)) {
            doThrow(new ResponseStatusException(response, "未取得官网正文")).when(previews).refresh(7L, url);
            assertThatThrownBy(() -> service.check(7L, 11L)).isInstanceOf(ResponseStatusException.class);
            assertThat(status(11)).isEqualTo("PUBLISHED");
            assertThat(service.pending(7L)).isEmpty();
        }
    }

    private void withdrawn() {
        doThrow(new OfficialSourceWithdrawal.Confirmed("该内容已经被撤销。")).when(previews).refresh(7L, url);
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM knowledge_documents WHERE id=?", String.class, id);
    }

    @Test void dismissedRawSnapshotSuppressesRepeatedSummaryDifference() throws Exception {
        reviewed(11, 7, url, "官网完整正文", "DISMISSED", "2026-10-11 13:00:00");
        fetch(url, "官网完整正文"); service.check(7L, 11L);
        assertThat(pending(11)).isZero(); assertThat(total()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT content_hash FROM knowledge_documents WHERE id=11", String.class))
                .isEqualTo(hash("人工整理摘要"));
    }

    @Test void pendingSnapshotIsNotAnApprovedBaselineOrDuplicated() throws Exception {
        reviewed(11, 7, url, "官网完整正文", "PENDING", "2026-10-11 13:00:00");
        fetch(url, "官网完整正文"); service.check(7L, 11L);
        assertThat(pending(11)).isEqualTo(1); assertThat(total()).isEqualTo(1);
    }

    @Test void aNewSourceObservationSupersedesOldPreviewsAndReturningToTheBaselineClearsTheQueue() throws Exception {
        reviewed(11, 7, url, "核读的官网正文", "DISMISSED", "2026-10-11 13:00:00");
        fetch(url, "第一份变更正文");
        service.check(7L, 11L);
        long earlier = service.pending(7L).get(0).id();
        fetch(url, "第二份变更正文");
        service.check(7L, 11L);
        assertThat(service.pending(7L)).singleElement().satisfies(candidate ->
                assertThat(candidate.detectedContent()).isEqualTo("第二份变更正文"));
        assertThatThrownBy(() -> service.apply(7L, earlier, 3L)).hasMessageContaining("被新版取代");
        fetch(url, "第一份变更正文");
        service.check(7L, 11L);
        assertThat(service.pending(7L)).extracting(KnowledgeUpdateCandidate::id).containsExactly(earlier);
        fetch(url, "核读的官网正文");
        service.check(7L, 11L);
        assertThat(service.pending(7L)).isEmpty();
        assertThat(total()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_update_candidates WHERE status='STALE_SOURCE'", Integer.class))
                .isEqualTo(2);
        assertThat(status(11)).isEqualTo("PUBLISHED");
    }

    @Test void archivedAndExpiredDocumentsCannotFillTheReviewQueue() throws Exception {
        for (long id : List.of(11L, 12L, 13L)) {
            if (id != 11L) insertDocument(id, 7, url, "人工整理摘要");
            reviewed(id, 7, url, "有更新的正文", "READY", "2026-10-11 13:00:00");
        }
        jdbc.update("UPDATE knowledge_documents SET status='ARCHIVED' WHERE id=12");
        jdbc.update("UPDATE knowledge_documents SET expires_at=? WHERE id=13", Timestamp.valueOf(KnowledgeFreshness.now().minusDays(1)));
        assertThat(service.pending(7L)).extracting(KnowledgeUpdateCandidate::documentId).containsExactly(11L);
        for (long id : List.of(12L, 13L)) {
            long candidate = jdbc.queryForObject("SELECT id FROM knowledge_update_candidates WHERE document_id=?", Long.class, id);
            assertThatThrownBy(() -> service.apply(7L, candidate, 3L)).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> service.dismiss(7L, candidate, 3L)).isInstanceOf(ResponseStatusException.class);
        }
        assertThat(total()).isEqualTo(3);
    }

    @Test void incompletePreviewCannotBecomeReadyOrOverwriteCuratedSummary() throws Exception {
        when(previews.refresh(7L, url)).thenReturn(new KnowledgeImportPreview("学生手册", "请下载附件", url, "URL", null,
                List.of(), List.of("正文有嵌入文件，需另行核读"), List.of("https://www.tsguas.edu.cn/old.pdf")));
        service.check(7L, 11L);
        var candidates = service.pending(7L);
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).status()).isEqualTo("INCOMPLETE");
        assertThat(candidates.get(0).canApply()).isFalse();
        assertThat(candidates.get(0).detectedContent()).contains("old.pdf", "提取尚不完整");
        assertThatThrownBy(() -> service.apply(7L, candidates.get(0).id(), 3L))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("不能用文字预览覆盖");
        assertThat(jdbc.queryForObject("SELECT content_hash FROM knowledge_documents WHERE id=11", String.class))
                .isEqualTo(hash("人工整理摘要"));
        when(previews.refresh(7L, url)).thenReturn(new KnowledgeImportPreview("学生手册", "请下载附件", url, "URL", null,
                List.of(), List.of("正文有嵌入文件，需另行核读"), List.of("https://www.tsguas.edu.cn/new.pdf")));
        service.check(7L, 11L);
        assertThat(service.pending(7L)).singleElement().satisfies(candidate ->
                assertThat(candidate.detectedContent()).contains("new.pdf").doesNotContain("old.pdf"));
        assertThat(total()).isEqualTo(2);
    }

    @Test void oldPendingRequiresFreshCompleteCheckBeforeApply() throws Exception {
        reviewed(11, 7, url, "官网正文", "PENDING", "2026-10-11 13:00:00");
        var candidate = service.pending(7L).get(0);
        assertThat(candidate.canApply()).isFalse();
        assertThat(candidate.reviewHint()).contains("重新检查");
        assertThatThrownBy(() -> service.apply(7L, candidate.id(), 3L)).hasMessageContaining("历史候选");
        fetch(url, "官网正文"); service.check(7L, 11L);
        assertThat(service.pending(7L).get(0).canApply()).isTrue();
        assertThat(total()).isEqualTo(1);
    }

    @Test void unreadAudioVideoCannotBecomePublishableEvenWithoutWarningText() throws Exception {
        for (String media : List.of("<video src='/guide.mp4'></video>",
                "<audio><source src='/guide.mp3'></audio>")) {
            var extracted = OfficialHtmlContent.extract(("<article><p>媒体说明</p>" + media + "</article>")
                    .getBytes(StandardCharsets.UTF_8), url);
            // Even a producer omitting optional warnings cannot bless unparsed resources.
            when(previews.refresh(7L, url)).thenReturn(new KnowledgeImportPreview("媒体须知", extracted.content(),
                    url, "URL", null, List.of(), media.contains("mp4") ? List.of() : null, extracted.unreadResources()));
            service.check(7L, 11L);
        }
        assertThat(service.pending(7L)).hasSize(1).allSatisfy(candidate -> {
            assertThat(candidate.status()).isEqualTo("INCOMPLETE");
            assertThat(candidate.canApply()).isFalse();
            assertThatThrownBy(() -> service.apply(7L, candidate.id(), 3L))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("不能用文字预览覆盖");
        });
        assertThat(jdbc.queryForObject("SELECT content_hash FROM knowledge_documents WHERE id=11", String.class))
                .isEqualTo(hash("人工整理摘要"));
    }

    @Test void dismissedPartialRechecksFinishNormallyAndChangedResourcesStillNeedReview() throws Exception {
        var warnings = List.of("音视频尚未核读");
        when(previews.refresh(7L, url)).thenReturn(new KnowledgeImportPreview("媒体须知", "媒体说明", url, "URL", null,
                List.of(), warnings, List.of("https://www.tsguas.edu.cn/old.mp4")));
        service.check(7L, 11L);
        long ignored = service.pending(7L).get(0).id();
        service.dismiss(7L, ignored, 3L);
        var review = jdbc.queryForMap("SELECT status,reviewed_by,reviewed_at,detected_hash FROM knowledge_update_candidates WHERE id=?", ignored);
        service.check(7L, 11L);
        service.check(7L, 11L);
        assertThat(service.pending(7L)).isEmpty();
        assertThat(total()).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT status,reviewed_by,reviewed_at,detected_hash FROM knowledge_update_candidates WHERE id=?", ignored))
                .isEqualTo(review);

        when(previews.refresh(7L, url)).thenReturn(new KnowledgeImportPreview("媒体须知", "媒体说明", url, "URL", null,
                List.of(), warnings, List.of("https://www.tsguas.edu.cn/new.mp4")));
        service.check(7L, 11L);
        assertThat(service.pending(7L)).hasSize(1).allSatisfy(candidate -> {
            assertThat(candidate.status()).isEqualTo("INCOMPLETE");
            assertThat(candidate.detectedContent()).contains("new.mp4");
            assertThat(candidate.canApply()).isFalse();
        });
        assertThat(total()).isEqualTo(2);

        // A later text-only snapshot is still reviewed; ignoring media never establishes a complete baseline.
        fetch(url, "媒体说明"); service.check(7L, 11L);
        assertThat(pending(11)).isEqualTo(1);
        assertThat(total()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT content_hash FROM knowledge_documents WHERE id=11", String.class))
                .isEqualTo(hash("人工整理摘要"));
    }

    @Test void anIgnoredPartialFromAnotherDocumentBaselineCannotHideANewReview() throws Exception {
        when(previews.refresh(7L, url)).thenReturn(new KnowledgeImportPreview("媒体须知", "媒体说明", url, "URL", null,
                List.of(), List.of(), List.of("https://www.tsguas.edu.cn/guide.mp4")));
        service.check(7L, 11L);
        service.dismiss(7L, service.pending(7L).get(0).id(), 3L);
        jdbc.update("UPDATE knowledge_documents SET content_hash=? WHERE id=11", hash("调整后的人工摘要"));
        assertThatThrownBy(() -> service.check(7L, 11L)).isInstanceOf(ResponseStatusException.class);
        assertThat(service.pending(7L)).isEmpty();
    }

    @Test void dismissingUnverifiedContentDoesNotInventCompleteSourceBaseline() throws Exception {
        reviewed(11, 7, url, "未核验正文", "INCOMPLETE", "2026-10-11 13:00:00");
        service.dismiss(7L, service.pending(7L).get(0).id(), 3L);
        assertThat(jdbc.queryForObject("SELECT status FROM knowledge_update_candidates", String.class))
                .isEqualTo("DISMISSED_PARTIAL");
        assertThat(service.pending(7L)).isEmpty();
    }

    @Test void explicitRevisionFamilyInheritsReviewedOriginalSnapshot() throws Exception {
        reviewed(11, 7, url, "官网完整正文", "APPLIED", "2026-10-11 13:00:00");
        successor(url); fetch(url, "官网完整正文"); service.check(7L, 42L);
        assertThat(pending(42)).isZero(); assertThat(total()).isEqualTo(1);
    }

    @Test void unrelatedSameUrlDoesNotBorrowAReview() throws Exception {
        insertDocument(52, 7, url, "无关主题");
        reviewed(52, 7, url, "官网完整正文", "DISMISSED", "2026-10-11 13:00:00");
        fetch(url, "官网完整正文"); service.check(7L, 11L);
        assertThat(pending(11)).isEqualTo(1); assertThat(total()).isEqualTo(2);
    }

    @Test void anotherSchoolCannotSupplyTheBaseline() throws Exception {
        insertDocument(52, 8, url, "其他学校");
        reviewed(52, 8, url, "官网完整正文", "DISMISSED", "2026-10-11 13:00:00");
        fetch(url, "官网完整正文"); service.check(7L, 11L);
        assertThat(pending(11)).isEqualTo(1); assertThat(total()).isEqualTo(2);
    }

    @Test void changingSourceDoesNotReuseEarlierFamilyUrl() throws Exception {
        reviewed(11, 7, url, "官网完整正文", "DISMISSED", "2026-10-11 13:00:00");
        String differentUrl = "https://www.tsguas.edu.cn/new.html";
        successor(differentUrl); fetch(differentUrl, "官网完整正文"); service.check(7L, 42L);
        assertThat(pending(42)).isEqualTo(1);
    }

    @Test void newerReviewedSnapshotWinsAndReappearanceIsNotSilentlySwallowed() throws Exception {
        reviewed(11, 7, url, "原文A", "DISMISSED", "2026-10-11 13:00:00");
        reviewed(11, 7, url, "原文B", "DISMISSED", "2026-10-11 14:00:00");
        fetch(url, "曾经出现的新版");
        service.check(7L, 11L);
        fetch(url, "原文A");
        assertThatThrownBy(() -> service.check(7L, 11L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(total()).isEqualTo(3); assertThat(pending(11)).isZero();
        assertThat(service.pending(7L)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_update_candidates WHERE status='DISMISSED'", Integer.class))
                .isEqualTo(2);
    }

    @Test void anAppliedCompleteSnapshotRollbackStillRequiresReview() throws Exception {
        reviewed(11, 7, url, "原文A", "APPLIED", "2026-10-11 13:00:00");
        reviewed(11, 7, url, "原文B", "DISMISSED", "2026-10-11 14:00:00");
        fetch(url, "原文A");
        assertThatThrownBy(() -> service.check(7L, 11L)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("官网正文回到已处理的历史快照");
        assertThat(total()).isEqualTo(2);
        assertThat(pending(11)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_update_candidates WHERE status='APPLIED'", Integer.class))
                .isEqualTo(1);
    }

    @Test void nullReviewActorDoesNotTurnAnOldDecisionIntoSourceVerification() throws Exception {
        reviewed(11, 7, url, "官网完整正文", "DISMISSED", "2026-10-11 13:00:00");
        jdbc.update("UPDATE knowledge_update_candidates SET reviewed_by=NULL");
        fetch(url, "官网完整正文");
        assertThatThrownBy(() -> service.check(7L, 11L)).isInstanceOf(ResponseStatusException.class);
        assertThat(pending(11)).isZero(); assertThat(total()).isEqualTo(1);
    }

    @Test void normalizedLineEndingsMatchReviewedSource() throws Exception {
        reviewed(11, 7, url, "正文一\n正文二", "DISMISSED", "2026-10-11 13:00:00");
        fetch(url, "正文一\r\n正文二\r\n"); service.check(7L, 11L);
        assertThat(total()).isEqualTo(1); assertThat(pending(11)).isZero();
    }

    private void successor(String sourceUrl) throws Exception {
        insertDocument(42, 7, sourceUrl, "新人工整理摘要");
        jdbc.update("UPDATE knowledge_documents SET status='ARCHIVED' WHERE id=11");
        jdbc.update("INSERT INTO knowledge_document_versions(document_id,root_document_id) VALUES(11,11),(42,11)");
    }
    private void insertDocument(long id, long school, String sourceUrl, String summary) throws Exception {
        jdbc.update("INSERT INTO knowledge_documents(id,school_id,status,source_url,content_hash) VALUES (?,?,'PUBLISHED',?,?)", id, school, sourceUrl, hash(summary));
    }
    private void reviewed(long document, long school, String sourceUrl, String raw, String status, String time) throws Exception {
        jdbc.update("INSERT INTO knowledge_update_candidates(school_id,document_id,source_url,detected_title,detected_content,"
                        + "previous_hash,detected_hash,status,reviewed_by,reviewed_at) VALUES (?,?,?,'官网标题',?,?,?,?,3,?)",
                school, document, sourceUrl, raw, hash("人工整理摘要"), hash(raw), status, Timestamp.valueOf(time));
    }
    private void fetch(String sourceUrl, String raw) {
        doReturn(new KnowledgeImportPreview("官网标题", raw, sourceUrl, "URL", null, List.of()))
                .when(previews).refresh(7L, sourceUrl);
    }
    private int total() { return jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_update_candidates", Integer.class); }
    private int pending(long document) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_update_candidates WHERE document_id=? AND status='READY'", Integer.class, document);
    }
    private String hash(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
