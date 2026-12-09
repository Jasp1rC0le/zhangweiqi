package com.campusai.jobs;

import com.campusai.knowledge.semantic.KnowledgeSemanticService;
import com.campusai.knowledge.importing.KnowledgeSourceRefreshService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class BackgroundJobWorker {
    private static final Logger log = LoggerFactory.getLogger(BackgroundJobWorker.class);

    private final BackgroundJobRepository jobs;
    private final KnowledgeSemanticService semantic;
    private final KnowledgeSourceRefreshService refresh;
    private final AdminFeedbackMail feedbackMail;

    public BackgroundJobWorker(BackgroundJobRepository jobs, KnowledgeSemanticService semantic,
                               KnowledgeSourceRefreshService refresh, AdminFeedbackMail feedbackMail) {
        this.jobs = jobs;
        this.semantic = semantic;
        this.refresh = refresh;
        this.feedbackMail = feedbackMail;
    }

    @Scheduled(scheduler = BackgroundJobScheduling.SCHEDULER,
            initialDelayString = "${app.jobs.initial-delay-millis:5000}",
            fixedDelayString = "${app.jobs.poll-millis:2000}")
    public void runNext() {
        BackgroundJob job = jobs.claim();
        if (job == null) return;
        try {
            if (job.refId() == null) {
                throw new IllegalArgumentException("unsupported job type");
            }
            if ("KNOWLEDGE_INDEX".equals(job.type())) {
                semantic.indexDocument(job.schoolId(), job.refId());
            } else if ("KNOWLEDGE_REFRESH".equals(job.type())) {
                String source = refresh.sourceUrlForRefresh(job.schoolId(), job.refId());
                if (source == null) {
                    jobs.cancel(job.id(),"资料状态或来源已变化，结束本次自动检查");
                    return;
                }
                if (jobs.deferForSourceOutage(job, source)) return;
                refresh.check(job.schoolId(), job.refId());
            } else if (AdminFeedbackMail.JOB_TYPE.equals(job.type())) {
                if (!feedbackMail.deliver(job.schoolId(), job.refId())) {
                    jobs.cancel(job.id(), "反馈已处理或接收账号已变化");
                    return;
                }
            } else {
                throw new IllegalArgumentException("unsupported job type");
            }
            jobs.complete(job.id());
        } catch (RuntimeException exception) {
            String error = exception.getClass().getSimpleName();
            if ("KNOWLEDGE_REFRESH".equals(job.type()) && exception instanceof ResponseStatusException response
                    && response.getReason() != null) {
                var status = response.getStatusCode();
                if (status.equals(HttpStatus.GATEWAY_TIMEOUT) || status.equals(HttpStatus.SERVICE_UNAVAILABLE)) {
                    error = BackgroundJobRepository.TEMPORARY_SOURCE_ERROR_PREFIX + response.getReason();
                    jobs.fail(job, error);
                } else {
                    // Respect a source's rate limit by waiting for the next scheduled recheck.
                    String prefix = status.equals(HttpStatus.TOO_MANY_REQUESTS)
                            ? BackgroundJobRepository.TEMPORARY_SOURCE_ERROR_PREFIX : "官网读取失败：";
                    error = prefix + response.getReason();
                    jobs.failWithoutRetry(job.id(), error);
                }
            } else {
                jobs.fail(job, error);
            }
            log.warn("后台任务 {} 第 {} 次执行失败: {}", job.id(), job.attemptCount(), error);
        }
    }

    @Scheduled(scheduler = BackgroundJobScheduling.SCHEDULER, initialDelay = 30_000, fixedDelay = 60_000)
    public void recoverInterruptedJobs() {
        int recovered = jobs.recoverStale();
        if (recovered > 0) log.warn("已恢复 {} 个中断的后台任务", recovered);
    }
}
