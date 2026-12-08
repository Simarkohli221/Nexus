package com.nexus.application.entity;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Application status, stored and serialized in lowercase exactly as in the Node backend.
 */
public enum ApplicationStatus {
    PENDING("pending"),
    APPROVED("approved"),
    REJECTED("rejected"),
    BLOCKED("blocked");

    /** Statuses that count as the student's single active application. */
    public static final Set<ApplicationStatus> ACTIVE = EnumSet.of(PENDING, BLOCKED);

    private final String value;

    ApplicationStatus(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    public boolean isActive() {
        return ACTIVE.contains(this);
    }

    public static Optional<ApplicationStatus> fromValue(String value) {
        return Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst();
    }
}
