package com.nexus.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables {@code @Scheduled} jobs (the pending-application reminder will use it).
 * Kept separate from the main class so web-slice tests don't start schedulers.
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
