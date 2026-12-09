package com.nexus.notification;

import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Delivers {@link NotificationEvent}s after the publishing transaction commits (nothing is
 * sent for a rolled-back change), on a small private thread pool so a slow or failing SMTP
 * server never delays or breaks a request.
 */
@Slf4j
@Component
public class NotificationListener implements DisposableBean {

    private final MailNotifier notifier;
    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

    public NotificationListener(MailNotifier notifier) {
        this.notifier = notifier;
        executor.setThreadNamePrefix("mail-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(1000);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
        if (!notifier.isEnabled()) {
            log.warn("Email notifications are disabled: set NEXUS_MAIL_USERNAME (or NEXUS_MAIL_FROM) and "
                    + "NEXUS_MAIL_PASSWORD to enable them");
        }
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onEvent(NotificationEvent event) {
        if (!notifier.isEnabled()) {
            return;
        }
        try {
            executor.execute(() -> notifier.send(event));
        } catch (RejectedExecutionException ex) {
            log.warn("Notification queue full; dropped {} email", event.getClass().getSimpleName());
        }
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
