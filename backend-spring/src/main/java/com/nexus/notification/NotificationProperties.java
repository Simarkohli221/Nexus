package com.nexus.notification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Email notification settings ({@code nexus.notifications.*}).
 *
 * @param enabled   master switch; without a {@code from} address nothing is sent either
 * @param from      sender address (NEXUS_MAIL_FROM, default NEXUS_MAIL_USERNAME)
 * @param appName   name used in subjects and signatures
 * @param reminders pending-application reminders
 */
@Validated
@ConfigurationProperties(prefix = "nexus.notifications")
public record NotificationProperties(
        boolean enabled,
        String from,
        @NotBlank String appName,
        @Valid @NotNull Reminders reminders) {

    public boolean canSend() {
        return enabled && from != null && !from.isBlank();
    }

    /**
     * @param enabled  run the scheduled job
     * @param cron     when it runs
     * @param zone     time zone of {@code cron}
     * @param minIdle  an application is reminded about only after this long without any activity
     * @param interval at least this long between two reminders for the same application
     * @param batchSize at most this many reminders per run
     */
    public record Reminders(
            boolean enabled,
            @NotBlank String cron,
            @NotBlank String zone,
            @NotNull Duration minIdle,
            @NotNull Duration interval,
            @Min(1) @Max(10000) int batchSize) {
    }
}
