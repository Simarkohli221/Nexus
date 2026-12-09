package com.nexus.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs {@link ReminderService} on {@code nexus.notifications.reminders.cron}. */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "nexus.notifications.reminders", name = "enabled", havingValue = "true")
public class ReminderScheduler {

    private final ReminderService reminders;

    public ReminderScheduler(ReminderService reminders) {
        this.reminders = reminders;
    }

    @Scheduled(cron = "${nexus.notifications.reminders.cron}", zone = "${nexus.notifications.reminders.zone}")
    public void run() {
        try {
            reminders.sendDueReminders();
        } catch (RuntimeException ex) {
            log.error("Reminder run failed", ex);
        }
    }
}
