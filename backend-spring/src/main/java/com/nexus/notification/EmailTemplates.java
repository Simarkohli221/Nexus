package com.nexus.notification;

import com.nexus.notification.NotificationEvent.ApplicationCleared;
import com.nexus.notification.NotificationEvent.ApplicationRejected;
import com.nexus.notification.NotificationEvent.ApplicationSubmitted;
import com.nexus.notification.NotificationEvent.PendingReminder;
import com.nexus.notification.NotificationEvent.StageApproved;
import com.nexus.notification.NotificationEvent.StudentRegistered;

/** Plain-text emails for each {@link NotificationEvent}. */
final class EmailTemplates {

    record Email(String subject, String body) {
    }

    private EmailTemplates() {
    }

    static Email render(NotificationEvent event, String appName, String frontendUrl) {
        String greeting = "Hello " + event.name() + ",\n\n";
        String signature = "\n\n— " + appName + "\n" + frontendUrl + "\n";
        return switch (event) {
            case StudentRegistered e -> new Email("Welcome to " + appName,
                    greeting + "Your student account has been created. You can now sign in and submit your "
                            + "No Dues clearance application." + signature);
            case ApplicationSubmitted e -> new Email("Application submitted",
                    greeting + "Your clearance application " + e.applicationId() + " has been submitted. "
                            + "Upload your ID, library and lab documents so the lab can review it." + signature);
            case StageApproved e -> new Email("Application approved by " + stageName(e.stage()),
                    greeting + "Your application " + e.applicationId() + " was approved by "
                            + stageName(e.stage()) + " and is now with " + stageName(e.nextStage()) + "."
                            + comment(e.comment()) + signature);
            case ApplicationRejected e -> new Email("Application rejected",
                    greeting + "Your application " + e.applicationId() + " was rejected by "
                            + stageName(e.stage())
                            + (e.automatic() ? " because the document check found critical issues" : "") + ".\n\n"
                            + "Reason: " + e.reason() + "\n\nYou can submit a new application once the issue "
                            + "is resolved." + signature);
            case ApplicationCleared e -> new Email("No Dues clearance approved",
                    greeting + "Your application " + e.applicationId() + " has received final approval: you are "
                            + "cleared. Your No Dues certificate can now be downloaded from your dashboard."
                            + signature);
            case PendingReminder e -> new Email("Reminder: Application Pending",
                    greeting + "Your application " + e.applicationId() + " is still pending approval (currently "
                            + "with " + stageName(e.stage()) + "). Please make sure all documents are uploaded "
                            + "and any outstanding dues are paid." + signature);
        };
    }

    private static String stageName(String stage) {
        return switch (stage) {
            case "lab" -> "the lab";
            case "hod" -> "the Head of Department";
            case "principal" -> "the Principal";
            case "completed" -> "no one (completed)";
            default -> stage;
        };
    }

    private static String comment(String comment) {
        return comment == null || comment.isBlank() ? "" : "\n\nReviewer's comment: " + comment;
    }
}
