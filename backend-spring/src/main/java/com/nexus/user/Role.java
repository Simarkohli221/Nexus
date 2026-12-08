package com.nexus.user;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Optional;

/**
 * User roles, stored and serialized in lowercase exactly as in the Node backend.
 */
public enum Role {
    STUDENT("student"),
    LAB("lab"),
    HOD("hod"),
    PRINCIPAL("principal");

    private final String value;

    Role(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    public boolean isStaff() {
        return this != STUDENT;
    }

    public static Optional<Role> fromValue(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String normalized = value.trim();
        return Arrays.stream(values()).filter(r -> r.value.equalsIgnoreCase(normalized)).findFirst();
    }

    @JsonCreator
    static Role fromJson(String value) {
        return fromValue(value).orElseThrow(() -> new IllegalArgumentException("Unknown role: " + value));
    }
}
