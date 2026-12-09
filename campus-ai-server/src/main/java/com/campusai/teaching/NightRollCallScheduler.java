package com.campusai.teaching;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.teaching.enabled", havingValue = "true")
public class NightRollCallScheduler {
    private static final Logger log = LoggerFactory.getLogger(NightRollCallScheduler.class);
    private final NightRollCallService rolls;

    public NightRollCallScheduler(NightRollCallService rolls) {
        this.rolls = rolls;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 * * * * *", zone = "Asia/Shanghai")
    public void openDueRounds() {
        try {
            for (var target : rolls.dueClasses()) {
                try {
                    rolls.openScheduledClass(target);
                } catch (RuntimeException failed) {
                    log.warn("Night roll call could not open class {} for {}. Retrying in the open window.",
                            target.classId(), target.day(), failed);
                }
            }
        } catch (RuntimeException failed) {
            log.warn("Night roll call could not read the due classes. Retrying in the open window.", failed);
        }
    }
}
