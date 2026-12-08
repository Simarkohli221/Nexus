package com.nexus.dues;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Optional;

/**
 * Dues status as stored by the Node backend.
 */
public enum DuesStatus {
    PENDING("pending"),
    CLEARED("cleared");

    private final String value;

    DuesStatus(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    public static Optional<DuesStatus> fromValue(String value) {
        return Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst();
    }
}
