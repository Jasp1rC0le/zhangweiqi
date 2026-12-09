package com.campusai.jobs;

import com.campusai.knowledge.semantic.KnowledgeSemanticService;
import com.campusai.knowledge.importing.KnowledgeSourceRefreshService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BackgroundJobWorkerTest {
    private final BackgroundJobRepository jobs = mock(BackgroundJobRepository.class);
    private final KnowledgeSemanticService semantic = mock(KnowledgeSemanticService.class);
    private final KnowledgeSourceRefreshService refresh = mock(KnowledgeSourceRefreshService.class);
    private final AdminFeedbackMail feedbackMail = mock(AdminFeedbackMail.class);
    private final BackgroundJobWorker worker = new BackgroundJobWorker(jobs, semantic, refresh, feedbackMail);

    @Test
    void completesKnowledgeIndexJob() {
        BackgroundJob job = new BackgroundJob(7L, 1L, "KNOWLEDGE_INDEX", 19L, 1, 5);
        when(jobs.claim()).thenReturn(job);

        worker.runNext();

        verify(semantic).indexDocument(1L, 19L);
        verify(jobs).complete(7L);
        verify(jobs, never()).fail(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void retriesFailedKnowledgeIndexJob() {
        BackgroundJob job = new BackgroundJob(7L, 1L, "KNOWLEDGE_INDEX", 19L, 2, 5);
        when(jobs.claim()).thenReturn(job);
        doThrow(new IllegalStateException("provider secret must not leak"))
                .when(semantic).indexDocument(1L, 19L);

        worker.runNext();

        verify(jobs).fail(job, "IllegalStateException");
        verify(jobs, never()).complete(7L);
    }

    @Test
    void idlePollDoesNothing() {
        worker.runNext();

        verify(semantic, never()).indexDocument(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void completesKnowledgeRefreshJob() {
        when(refresh.sourceUrlForRefresh(1L,20L)).thenReturn("https://tsg.tsguas.edu.cn/example.htm");
        BackgroundJob job = new BackgroundJob(8L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 5);
        when(jobs.claim()).thenReturn(job);

        worker.runNext();

        verify(refresh).check(1L, 20L);
        verify(jobs).complete(8L);
    }

    @Test
    void recordsTemporaryReadFailuresForScheduledRecovery() {
        var job = new BackgroundJob(8L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 2);
        when(jobs.claim()).thenReturn(job);
        when(refresh.sourceUrlForRefresh(1L, 20L)).thenReturn("https://tsg.tsguas.edu.cn/example.htm");
        doThrow(new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "官网响应超时，未取得网页内容"))
                .when(refresh).check(1L, 20L);

        worker.runNext();

        verify(jobs).fail(job, BackgroundJobRepository.TEMPORARY_SOURCE_ERROR_PREFIX + "官网响应超时，未取得网页内容");
        verify(jobs, never()).complete(8L);
    }

    @Test
    void postponesAnAutomaticCheckWithoutReadingTheSourceOrReportingItCompleted() {
        var job = new BackgroundJob(8L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 2);
        String source = "https://tsg.tsguas.edu.cn/example.htm";
        when(jobs.claim()).thenReturn(job);
        when(refresh.sourceUrlForRefresh(1L, 20L)).thenReturn(source);
        when(jobs.deferForSourceOutage(job, source)).thenReturn(true);

        worker.runNext();

        verify(jobs).deferForSourceOutage(job, source);
        verify(refresh, never()).check(1L, 20L);
        verify(jobs, never()).complete(8L);
        verify(jobs, never()).fail(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void rateLimitsSkipImmediateRetryButRemainEligibleForScheduledRecovery() {
        var job = new BackgroundJob(8L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 2);
        when(jobs.claim()).thenReturn(job);
        when(refresh.sourceUrlForRefresh(1L, 20L)).thenReturn("https://tsg.tsguas.edu.cn/example.htm");
        doThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "网页返回状态 429"))
                .when(refresh).check(1L, 20L);

        worker.runNext();

        verify(jobs).failWithoutRetry(8L, BackgroundJobRepository.TEMPORARY_SOURCE_ERROR_PREFIX + "网页返回状态 429");
        verify(jobs, never()).fail(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void permanentReadFailuresUseOnlyOneAttempt() {
        var job = new BackgroundJob(8L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 2);
        when(jobs.claim()).thenReturn(job);
        when(refresh.sourceUrlForRefresh(1L, 20L)).thenReturn("https://tsg.tsguas.edu.cn/example.htm");
        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "网页返回状态 404"))
                .when(refresh).check(1L, 20L);

        worker.runNext();

        verify(jobs).failWithoutRetry(8L, "官网读取失败：网页返回状态 404");
        verify(jobs, never()).fail(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
    }
    @Test void retiredSourcesCancelWithoutFetchOrRetry() {
        var job=new BackgroundJob(9L,1L,"KNOWLEDGE_REFRESH",20L,1,5);when(jobs.claim()).thenReturn(job);
        worker.runNext();verify(jobs).cancel(9L,"资料状态或来源已变化，结束本次自动检查");
        verify(refresh,never()).check(1L,20L);verify(jobs,never()).complete(9L);
        verify(jobs,never()).fail(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
    }
}
