package com.nexus.notification;

/**
 * Something a person should be told by email. Published inside the business transaction;
 * delivered only after that transaction commits (see {@link NotificationListener}).
 *
 * <p>Each event carries the recipient snapshot taken in the transaction, so delivery needs
 * no database access.
 */
public sealed interface NotificationEvent {

    String email();

    String name();

    record StudentRegistered(String name, String email) implements NotificationEvent {
    }

    record ApplicationSubmitted(String applicationId, String name, String email) implements NotificationEvent {
    }

    /** Approved at {@code stage} (lab or hod) and moved on to {@code nextStage}. */
    record StageApproved(String applicationId, String name, String email, String stage, String nextStage,
                         String comment) implements NotificationEvent {
    }

    /** {@code automatic}: rejected by the AI critical-issue check rather than by the reviewer. */
    record ApplicationRejected(String applicationId, String name, String email, String stage, String reason,
                               boolean automatic) implements NotificationEvent {
    }

    /** Final (principal) approval: the student is cleared and the certificate is available. */
    record ApplicationCleared(String applicationId, String name, String email) implements NotificationEvent {
    }

    record PendingReminder(String applicationId, String name, String email, String stage)
            implements NotificationEvent {
    }
}
