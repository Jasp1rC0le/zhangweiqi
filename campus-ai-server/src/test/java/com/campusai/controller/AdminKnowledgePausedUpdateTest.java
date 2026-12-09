package com.campusai.controller;

import com.campusai.jobs.BackgroundJobRepository;
import com.campusai.service.KnowledgeDocumentService;
import com.campusai.service.UserService;
import com.campusai.user.entity.User;
import com.campusai.knowledge.entity.KnowledgeDocument;
import com.campusai.knowledge.importing.KnowledgeImportPreviewService;
import com.campusai.knowledge.importing.KnowledgeSourceRefreshService;
import com.campusai.mapper.KnowledgeDocumentMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminKnowledgePausedUpdateTest {
    final KnowledgeDocumentService documents=mock(KnowledgeDocumentService.class);
    final UserService users=mock(UserService.class);
    final BackgroundJobRepository jobs=mock(BackgroundJobRepository.class);
    final KnowledgeImportPreviewService preview = new KnowledgeImportPreviewService(mock(KnowledgeDocumentMapper.class), "tsguas.edu.cn");
    final KnowledgeSourceRefreshService sources = new KnowledgeSourceRefreshService(preview, null, documents, null,
            mock(org.springframework.transaction.PlatformTransactionManager.class));
    void admin() {
        var user=new User();user.setRole("ADMIN");user.setStatus(1);user.setSchoolId(7L);
        when(users.getById(1L)).thenReturn(user);
    }
    @Test void pausedManualSourceUpdateCannotSilentlyAccumulatePendingJobs() {
        admin();var controller=new AdminKnowledgeController(documents,null,users,null,null,null,jobs,false);
        assertThatThrownBy(()->controller.checkUpdate(1L,"ADMIN",4L))
                .isInstanceOfSatisfying(ResponseStatusException.class,error->{
                    assertThat(error.getStatusCode().value()).isEqualTo(503);
                    assertThat(error.getReason()).contains("未加入队列");
                });
        verifyNoInteractions(jobs,documents);
    }
    @Test void roleAndRevocationAreCheckedBeforeRuntimeGate() {
        var controller=new AdminKnowledgeController(documents,null,users,null,null,null,jobs,false);
        assertThatThrownBy(()->controller.checkUpdate(1L,"STUDENT",4L))
                .isInstanceOfSatisfying(ResponseStatusException.class,error->assertThat(error.getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(users,jobs,documents);
        var user=new User();user.setRole("STUDENT");user.setStatus(1);when(users.getById(1L)).thenReturn(user);
        assertThatThrownBy(()->controller.checkUpdate(1L,"ADMIN",4L)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(jobs,documents);
    }
    @Test void enabledUpdatesStillUseCurrentSchoolAndPublishedSource() {
        admin();
        var controller = new AdminKnowledgeController(documents, null, users, null, preview, sources, jobs, true);
        var document=new KnowledgeDocument();document.setStatus("PUBLISHED");document.setSourceUrl("https://www.tsguas.edu.cn/xxgk.htm");
        when(documents.findOne(7L,4L)).thenReturn(document);
        when(jobs.enqueueKnowledgeRefreshNow(7L,4L)).thenReturn(55L);
        var queued = controller.checkUpdate(1L,"ADMIN",4L);
        assertThat(queued.getStatusCode().value()).isEqualTo(202);
        assertThat(queued.getBody()).isEqualTo(new AdminKnowledgeController.QueuedSourceCheck(55L,4L));
        verify(jobs).enqueueKnowledgeRefreshNow(7L,4L);
        document.setStatus("ARCHIVED");
        assertThatThrownBy(()->controller.checkUpdate(1L,"ADMIN",4L)).isInstanceOf(ResponseStatusException.class);
        verifyNoMoreInteractions(jobs);
    }

    @Test void externalReferenceDoesNotEnqueueAnUnsupportedRead() {
        admin();
        var controller = new AdminKnowledgeController(documents, null, users, null, preview, sources, jobs, true);
        var document = new KnowledgeDocument();
        document.setStatus("PUBLISHED");
        document.setSourceUrl("https://kl.chsi.com.cn/wap/help/");
        when(documents.findOne(7L, 4L)).thenReturn(document);

        assertThatThrownBy(() -> controller.checkUpdate(1L, "ADMIN", 4L))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getReason()).contains("学校官网HTTPS链接"));
        verifyNoInteractions(jobs);
    }

    @Test void theManualCheckSharesTheApprovedExamNoticePolicyAndRefusesAnExpiredReference() {
        admin();
        var controller = new AdminKnowledgeController(documents, null, users, null, preview, sources, jobs, true);
        var document = new KnowledgeDocument();
        document.setStatus("PUBLISHED");
        document.setSourceUrl("https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=260111");
        when(documents.findOne(7L, 4L)).thenReturn(document);
        assertThat(controller.checkUpdate(1L, "ADMIN", 4L).getStatusCode().value()).isEqualTo(202);
        verify(jobs).enqueueKnowledgeRefreshNow(7L, 4L);
        document.setExpiresAt(java.time.LocalDateTime.of(2025, 1, 1, 0, 0));
        assertThatThrownBy(() -> controller.checkUpdate(1L, "ADMIN", 4L))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
        verifyNoMoreInteractions(jobs);
    }
}
