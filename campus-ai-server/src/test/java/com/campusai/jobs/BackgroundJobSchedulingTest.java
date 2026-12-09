package com.campusai.jobs;

import com.campusai.knowledge.importing.KnowledgeSourceRefreshService;
import com.campusai.knowledge.semantic.KnowledgeSemanticService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Timeout(12)
class BackgroundJobSchedulingTest {
    @Test
    void defaultSchedulerCanRunWhileTheBackgroundWorkerWaitsForAnOfficialSource() {
        BackgroundJobRepository jobs = mock(BackgroundJobRepository.class);
        KnowledgeSourceRefreshService refresh = mock(KnowledgeSourceRefreshService.class);
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch finishRead = new CountDownLatch(1);
        when(jobs.claim()).thenReturn(new BackgroundJob(8L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 2));
        when(refresh.sourceUrlForRefresh(1L, 20L)).thenReturn("https://tsg.tsguas.edu.cn/example.htm");
        doAnswer(invocation -> {
            reading.countDown();
            finishRead.await(6, TimeUnit.SECONDS);
            return null;
        }).when(refresh).check(1L, 20L);

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(SchedulingTestConfiguration.class, BackgroundJobScheduling.class,
                        BackgroundJobWorker.class)
                .withBean(BackgroundJobRepository.class, () -> jobs)
                .withBean(KnowledgeSourceRefreshService.class, () -> refresh)
                .withBean(KnowledgeSemanticService.class, () -> mock(KnowledgeSemanticService.class))
                .withBean(AdminFeedbackMail.class, () -> mock(AdminFeedbackMail.class))
                .withPropertyValues("app.jobs.initial-delay-millis=0", "app.jobs.poll-millis=3600000")
                .run(context -> {
                    try {
                        assertThat(context).hasNotFailed();
                        assertThat(reading.await(4, TimeUnit.SECONDS)).isTrue();
                        CountDownLatch otherTask = new CountDownLatch(1);
                        context.getBean("taskScheduler", TaskScheduler.class).schedule(otherTask::countDown, Instant.now());
                        assertThat(otherTask.await(1, TimeUnit.SECONDS))
                                .as("other scheduled work can run before the source read returns").isTrue();
                    } finally {
                        finishRead.countDown();
                    }
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingTestConfiguration {}
}
