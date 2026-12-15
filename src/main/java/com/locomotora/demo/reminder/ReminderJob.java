package com.locomotora.demo.reminder;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Revisa los recordatorios cada 15 minutos mientras el servidor esta despierto (y 2 minutos despues de
 * arrancar, para cuando lo despierta el cron).
 */
@Component
public class ReminderJob {
    private static final Logger log = LoggerFactory.getLogger(ReminderJob.class);

    private final ReminderService reminderService;
    private final boolean enabled;

    public ReminderJob(ReminderService reminderService, @Value("${locomotora.reminders.enabled:true}") boolean enabled) {
        this.reminderService = reminderService;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "${locomotora.reminders.initial-delay:PT2M}",
            fixedDelayString = "${locomotora.reminders.interval:PT15M}")
    public void run() {
        if (!enabled) {
            return;
        }
        int sent = reminderService.tick(Instant.now());
        if (sent > 0) {
            log.info("Workout reminders sent: {}", sent);
        }
    }
}
