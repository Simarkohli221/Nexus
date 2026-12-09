package com.nexus.application.entity;

/**
 * Timeline action values written by the workflow (free text in MongoDB; kept identical).
 */
public final class TimelineAction {

    public static final String CREATED = "created";
    public static final String APPROVED = "approved";
    public static final String REJECTED = "rejected";
    public static final String AUTO_REJECTED = "auto-rejected";

    private TimelineAction() {
    }
}
