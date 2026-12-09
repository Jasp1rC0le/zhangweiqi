package com.campusai.knowledge.importing;

import com.campusai.jobs.BackgroundJobRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.SimpleTriggerContext;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Timeout(10)
class KnowledgeRefreshSchedulerConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(BackgroundJobRepository.class, () -> mock(BackgroundJobRepository.class))
            .withBean(KnowledgeImportPreviewService.class, () -> mock(KnowledgeImportPreviewService.class))
            .withUserConfiguration(KnowledgeRefreshScheduler.class);

    @Test void disablingJobsAlsoDisablesSourceEnqueueing() {
        runner.withPropertyValues("app.jobs.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean(KnowledgeRefreshScheduler.class));
    }

    @Test void enabledJobsKeepSourceEnqueueing() {
        runner.withPropertyValues("app.jobs.enabled=true").run(context ->
                assertThat(context).hasSingleBean(KnowledgeRefreshScheduler.class));
    }

    @Test void existingDefaultRemainsEnabled() {
        runner.run(context -> assertThat(context).hasSingleBean(KnowledgeRefreshScheduler.class));
    }

    @Test void publishedScheduleRunsFourDaytimeBatchesInBeijingTime() {
        runner.withUserConfiguration(SchedulingEnabled.class).run(context -> {
            var tasks = context.getBean(ScheduledTaskHolder.class).getScheduledTasks();
            assertThat(tasks).hasSize(1);
            var trigger = ((CronTask) tasks.iterator().next().getTask()).getTrigger();
            var start = Instant.parse("2026-11-28T18:00:00Z");
            var history = new SimpleTriggerContext(Clock.fixed(start, ZoneOffset.UTC));
            for (String time : new String[] {"00:00:00", "03:00:00", "06:00:00", "09:00:00"}) {
                Instant next = trigger.nextExecution(history);
                assertThat(next).isEqualTo(Instant.parse("2026-11-29T" + time + "Z"));
                history.update(next, next, next);
            }
            assertThat(trigger.nextExecution(history)).isEqualTo(Instant.parse("2026-11-30T00:00:00Z"));
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingEnabled { }
}
