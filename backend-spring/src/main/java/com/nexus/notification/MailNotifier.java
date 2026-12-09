package com.nexus.notification;

import com.nexus.common.config.NexusProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends one notification email. Never throws: an SMTP failure is logged (without the
 * message body) and reported as {@code false}, so callers' workflows are unaffected.
 */
@Slf4j
@Component
public class MailNotifier {

    private final ObjectProvider<JavaMailSender> mailSender;
    private final NotificationProperties properties;
    private final NexusProperties nexus;

    public MailNotifier(ObjectProvider<JavaMailSender> mailSender, NotificationProperties properties,
                        NexusProperties nexus) {
        this.mailSender = mailSender;
        this.properties = properties;
        this.nexus = nexus;
    }

    public boolean isEnabled() {
        return properties.canSend() && mailSender.getIfAvailable() != null;
    }

    public boolean send(NotificationEvent event) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (!properties.canSend() || sender == null) {
            log.debug("Email disabled; not sending {}", event.getClass().getSimpleName());
            return false;
        }
        if (event.email() == null || event.email().isBlank()) {
            return false;
        }
        EmailTemplates.Email email = EmailTemplates.render(event, properties.appName(), nexus.frontendBaseUrl());
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(event.email());
        message.setSubject(email.subject());
        message.setText(email.body());
        try {
            sender.send(message);
            log.info("Sent {} email", event.getClass().getSimpleName());
            return true;
        } catch (RuntimeException ex) { // MailException and anything unexpected
            log.warn("Could not send {} email: {}", event.getClass().getSimpleName(), ex.getClass().getSimpleName()
                    + (ex.getMessage() == null ? "" : " - " + firstLine(ex.getMessage())));
            return false;
        }
    }

    private static String firstLine(String message) {
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }
}
