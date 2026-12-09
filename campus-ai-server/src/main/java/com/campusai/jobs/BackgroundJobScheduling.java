package com.campusai.jobs;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class BackgroundJobScheduling {
    static final String SCHEDULER = "backgroundJobScheduler";

    @Bean(name = SCHEDULER, defaultCandidate = false)
    ThreadPoolTaskScheduler backgroundJobScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        // Keep job processing serial without occupying the application scheduler during I/O.
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("background-jobs-");
        return scheduler;
    }
}
