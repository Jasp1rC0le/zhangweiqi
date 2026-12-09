package com.campusai.knowledge.importing;

import com.campusai.dto.KnowledgeImportPreview;
import com.campusai.dto.CreateKnowledgeDocumentRequest;
import com.campusai.dto.KnowledgeImportResponse;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.entity.KnowledgeDocument;
import com.campusai.mapper.KnowledgeDocumentMapper;
import com.campusai.service.KnowledgeDocumentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.sql.ResultSet;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Timeout(10)
class KnowledgeSourceRefreshServiceTest {
    private final KnowledgeImportPreviewService previews = mock(KnowledgeImportPreviewService.class);
    private final KnowledgeDocumentMapper documents = mock(KnowledgeDocumentMapper.class);
    private final KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final KnowledgeSourceRefreshService service = new KnowledgeSourceRefreshService(
            previews, documents, documentService, jdbc, mock(org.springframework.transaction.PlatformTransactionManager.class));

    @BeforeEach
    void useTheCurrentDocumentForLockedReads() {
        when(documents.findLockedByIdAndSchoolId(anyLong(), anyLong())).thenAnswer(call ->
                documents.findByIdAndSchoolId(call.getArgument(0), call.getArgument(1)));
    }

    @Test
    void unknownPageLayoutCannotCreateSourceChangeFromNavigation() throws Exception {
        KnowledgeDocument document = document("old");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(document);
        when(previews.refresh(7L, document.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "页面预览", "导航和推荐新闻", document.getSourceUrl(), "URL", null, List.of(),
                List.of(OfficialHtmlContent.FALLBACK_WARNING)));
        assertThatThrownBy(() -> service.check(7L, 11L)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("未定位独立正文");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void unchangedSourceDoesNotCreateCandidate() throws Exception {
        KnowledgeDocument document = document("unchanged");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(document);
        when(previews.refresh(7L, document.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "通知", "unchanged", document.getSourceUrl(), "URL", 11L, List.of()));

        service.check(7L, 11L);

        verify(jdbc, never()).update(startsWith("INSERT INTO knowledge_update_candidates"), any(Object[].class));
    }

    @Test
    void changedSourceCreatesReviewCandidate() throws Exception {
        KnowledgeDocument document = document("old");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(document);
        when(previews.refresh(7L, document.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "新通知", "new content", document.getSourceUrl(), "URL", null, List.of(11L)));

        service.check(7L, 11L);

        verify(jdbc).update(startsWith("INSERT INTO knowledge_update_candidates"), any(Object[].class));
    }

    @Test
    void createsAReviewCandidateForTheMatchingExamBoardNotice() throws Exception {
        var document = document("old");
        document.setTitle("2026下半年四六级笔试考生须知");
        document.setSourceUrl("https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=262.2");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(document);
        var original = "2026 下半年全国大学英语四、六级考试（CET）考生须知\n开考科目及时间";
        when(previews.refresh(7L, document.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "笔试须知", original, document.getSourceUrl(), "URL", null, List.of()));

        service.check(7L, 11L);

        verify(jdbc).update(startsWith("INSERT INTO knowledge_update_candidates"), any(Object[].class));
    }

    @Test
    void refusesToAssociateAnotherExamEditionOrCategoryWithTheCurrentDocument() throws Exception {
        var document = document("old");
        document.setTitle("2026下半年四六级口试考生须知");
        document.setSourceUrl("https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET-SET.pdf?v=262.2");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(document);
        for (String original : List.of(
                "2027 年上半年全国大学英语四、六级考试口语考试（CET-SET）考 生 须 知",
                "2026 下半年全国大学英语四、六级考试（CET）考生须知")) {
            when(previews.refresh(7L, document.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                    "考试须知", original, document.getSourceUrl(), "URL", null, List.of()));
            assertThatThrownBy(() -> service.check(7L, 11L)).isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("批次或类别");
        }
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void reviewedRawSnapshotIsComparedToSourceInsteadOfCuratedSummary() throws Exception {
        sourceCheck("人工整理摘要", "官网完整正文");
        reviewedSnapshot(hash("官网完整正文"));
        service.check(7L, 11L);
        verify(jdbc, never()).update(startsWith("INSERT INTO knowledge_update_candidates"), any(Object[].class));
    }

    @Test
    void sourceChangeIsDetectedEvenWhenNewRawTextEqualsKnowledgeSummary() throws Exception {
        sourceCheck("新版原文", "新版原文");
        reviewedSnapshot(hash("旧版原文"));
        service.check(7L, 11L);
        verify(jdbc).update(startsWith("INSERT INTO knowledge_update_candidates"), any(Object[].class));
    }

    @Test
    void corruptOrMissingReviewedHashDoesNotSuppressSourceReview() throws Exception {
        sourceCheck("人工摘要", "官网正文");
        reviewedSnapshot("not-a-hash");
        service.check(7L, 11L);
        verify(jdbc).update(startsWith("INSERT INTO knowledge_update_candidates"), any(Object[].class));
    }

    @Test
    void previouslyReviewedSourceReappearanceFailsWithoutOverwritingAudit() throws Exception {
        sourceCheck("人工摘要", "曾经忽略的原文");
        reviewedSnapshot(hash("最近核对的不同原文"));
        when(jdbc.queryForList(startsWith("SELECT status FROM knowledge_update_candidates"),
                eq(String.class), eq(11L), eq(7L), eq(hash("曾经忽略的原文"))))
                .thenReturn(List.of("DISMISSED"));
        assertConflict(() -> service.check(7L, 11L));
        verify(jdbc, never()).update(startsWith("INSERT INTO knowledge_update_candidates"), any(Object[].class));
    }

    private void sourceCheck(String summary, String raw) throws Exception {
        KnowledgeDocument document = document(summary);
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(document);
        when(previews.refresh(7L, document.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "官网通知", raw, document.getSourceUrl(), "URL", null, List.of()));
    }

    private void reviewedSnapshot(String hash) throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getString("detected_hash")).thenReturn(hash);
        doAnswer(call -> List.of(((RowMapper<?>) call.getArgument(1)).mapRow(row, 0)))
                .when(jdbc).query(startsWith("SELECT candidate.detected_hash"),
                        any(RowMapper.class), eq(11L), eq(7L), eq("https://www.tsguas.edu.cn/notice.html"));
    }

    @Test
    void retiredDuringFetchDoesNotQueueStaleCandidate() throws Exception {
        KnowledgeDocument before = document("old");
        KnowledgeDocument retired = document("old");
        retired.setStatus("ARCHIVED");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(before, retired);
        when(previews.refresh(7L, before.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "新通知", "new content", before.getSourceUrl(), "URL", null, List.of()));
        assertConflict(() -> service.check(7L, 11L));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void sourceEditedDuringFetchDoesNotQueueStaleCandidate() throws Exception {
        KnowledgeDocument before = document("old");
        KnowledgeDocument edited = document("old");
        edited.setSourceUrl("https://www.tsguas.edu.cn/new.html");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(before, edited);
        when(previews.refresh(7L, before.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "新通知", "new content", before.getSourceUrl(), "URL", null, List.of()));
        assertConflict(() -> service.check(7L, 11L));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void contentEditedDuringFetchDoesNotQueueStaleCandidate() throws Exception {
        KnowledgeDocument before = document("old");
        when(documents.findByIdAndSchoolId(11L, 7L)).thenReturn(before, document("edited"));
        when(previews.refresh(7L, before.getSourceUrl())).thenReturn(new KnowledgeImportPreview(
                "新通知", "new content", before.getSourceUrl(), "URL", null, List.of()));
        assertConflict(() -> service.check(7L, 11L));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void missingOrOtherSchoolCandidateCannotPublish() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(29L), eq(7L))).thenReturn(List.of());
        assertConflict(() -> service.apply(7L, 29L, 3L));
        verify(documents, never()).findLockedByIdAndSchoolId(any(), any());
        verify(documentService, never()).revise(any(), any(), any(), any());
    }

    @Test
    void appliesMatchingCandidateWithoutExtendingDatesOrLosingMetadata() throws Exception {
        KnowledgeDocument baseline = document("old");
        baseline.setTitle("已审标题");
        baseline.setCategory("办事");
        baseline.setSourceDepartment("教务处");
        baseline.setPublishedAt(LocalDateTime.of(2024, 9, 1, 0, 0));
        baseline.setEffectiveAt(LocalDateTime.of(2024, 9, 2, 0, 0));
        baseline.setExpiresAt(KnowledgeFreshness.now().plusMonths(3));
        baseline.setReviewedAt(LocalDateTime.of(2026, 10, 1, 0, 0));
        baseline.setReviewAfter(LocalDateTime.of(2026, 11, 1, 0, 0));
        baseline.setReviewNote("旧正文核读依据");
        candidate(baseline, "new content", hash("new content"));
        when(documentService.revise(eq(7L), eq(11L), eq(3L), any()))
                .thenReturn(new KnowledgeImportResponse(42L, 1, false));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(service.apply(7L, 29L, 3L).documentId()).isEqualTo(42L);
        ArgumentCaptor<CreateKnowledgeDocumentRequest> request = ArgumentCaptor.forClass(CreateKnowledgeDocumentRequest.class);
        verify(documentService).revise(eq(7L), eq(11L), eq(3L), request.capture());
        assertThat(request.getValue().getCategory()).isEqualTo("办事");
        assertThat(request.getValue().getSourceDepartment()).isEqualTo("教务处");
        assertThat(request.getValue().getPublishedAt()).isEqualTo(baseline.getPublishedAt());
        assertThat(request.getValue().getEffectiveAt()).isEqualTo(baseline.getEffectiveAt());
        assertThat(request.getValue().getExpiresAt()).isEqualTo(baseline.getExpiresAt());
        assertThat(request.getValue().hasReviewFields()).isFalse();
        assertThat(request.getValue().getReviewedAt()).isNull();
        assertThat(request.getValue().getReviewAfter()).isNull();
        assertThat(request.getValue().getReviewNote()).isNull();
        verify(documents).findLockedByIdAndSchoolId(11L, 7L);
    }

    @Test
    void rejectsEditedBaseline() throws Exception {
        KnowledgeDocument baseline = document("old");
        candidate(baseline, "new content", hash("new content"));
        doReturn(document("edited")).when(documents).findLockedByIdAndSchoolId(11L, 7L);
        assertConflict(() -> service.apply(7L, 29L, 3L));
        verify(documentService, never()).revise(any(), any(), any(), any());
    }

    @Test
    void rejectsChangedSourceEvenWhenContentIsUnchanged() throws Exception {
        KnowledgeDocument baseline = document("old");
        candidate(baseline, "new content", hash("new content"));
        KnowledgeDocument edited = document("old");
        edited.setSourceUrl("https://www.tsguas.edu.cn/other.html");
        doReturn(edited).when(documents).findLockedByIdAndSchoolId(11L, 7L);
        assertConflict(() -> service.apply(7L, 29L, 3L));
        verify(documentService, never()).revise(any(), any(), any(), any());
    }

    @Test
    void rejectsArchivedBaseline() throws Exception {
        KnowledgeDocument baseline = document("old");
        candidate(baseline, "new content", hash("new content"));
        baseline.setStatus("ARCHIVED");
        assertConflict(() -> service.apply(7L, 29L, 3L));
        verify(documentService, never()).revise(any(), any(), any(), any());
    }

    @Test
    void rejectsCorruptedCandidateContent() throws Exception {
        candidate(document("old"), "unexpected content", hash("new content"));
        assertConflict(() -> service.apply(7L, 29L, 3L));
        verify(documentService, never()).revise(any(), any(), any(), any());
    }

    @Test
    void rejectsMissingBaseline() throws Exception {
        candidate(document("old"), "new content", hash("new content"));
        doReturn(null).when(documents).findLockedByIdAndSchoolId(11L, 7L);
        assertConflict(() -> service.apply(7L, 29L, 3L));
        verify(documentService, never()).revise(any(), any(), any(), any());
    }

    @Test
    void failsIfCandidateReviewWasNotRecorded() throws Exception {
        candidate(document("old"), "new content", hash("new content"));
        when(documentService.revise(eq(7L), eq(11L), eq(3L), any()))
                .thenReturn(new KnowledgeImportResponse(42L, 1, false));
        // A thrown runtime conflict makes the real transaction roll back the revision as well.
        assertConflict(() -> service.apply(7L, 29L, 3L));
    }

    private void candidate(KnowledgeDocument baseline, String content, String detectedHash) throws Exception {
        ResultSet result = mock(ResultSet.class);
        when(result.getLong("document_id")).thenReturn(11L);
        when(result.getString("source_url")).thenReturn(baseline.getSourceUrl());
        when(result.getString("detected_title")).thenReturn("官网标题");
        when(result.getString("detected_content")).thenReturn(content);
        when(result.getString("previous_hash")).thenReturn(baseline.getContentHash());
        when(result.getString("detected_hash")).thenReturn(detectedHash);
        when(result.getString("status")).thenReturn("READY");
        doAnswer(invocation -> List.of(((RowMapper<?>) invocation.getArgument(1)).mapRow(result, 0)))
                .when(jdbc).query(anyString(), any(RowMapper.class), eq(29L), eq(7L));
        doReturn(baseline).when(documents).findLockedByIdAndSchoolId(11L, 7L);
    }

    private void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    private String hash(String content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(content.getBytes(StandardCharsets.UTF_8)));
    }

    private KnowledgeDocument document(String content) throws Exception {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setId(11L);
        document.setSchoolId(7L);
        document.setStatus("PUBLISHED");
        document.setSourceUrl("https://www.tsguas.edu.cn/notice.html");
        document.setContentHash(hash(content));
        return document;
    }
    @Test void onlyCurrentlyPublishedLinkedSourcesAreRefreshable() throws Exception {
        assertThat(service.sourceUrlForRefresh(1L,2L)).isNull();var doc=document("old");when(documents.findByIdAndSchoolId(2L,1L)).thenReturn(doc);
        assertThat(service.sourceUrlForRefresh(1L,2L)).isEqualTo(doc.getSourceUrl());doc.setStatus("ARCHIVED");assertThat(service.sourceUrlForRefresh(1L,2L)).isNull();
        doc.setStatus("PUBLISHED");doc.setExpiresAt(java.time.LocalDateTime.of(2025,1,1,0,0));
        assertThat(service.sourceUrlForRefresh(1L,2L)).isNull();
        doc.setExpiresAt(null);doc.setHasSuccessor(true);
        assertThat(service.sourceUrlForRefresh(1L,2L)).isNull();
        doc.setHasSuccessor(false);
        doc.setStatus("PUBLISHED");doc.setSourceUrl("");assertThat(service.sourceUrlForRefresh(1L,2L)).isNull();
    }
}
