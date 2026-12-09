package com.nexus.application.entity;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Clearance document types. Every type is required before any stage can approve.
 */
public enum DocumentType {
    ID("id"),
    LIBRARY("library"),
    LAB("lab");

    /** Required documents, in the order the Node backend reported missing ones. */
    public static final List<DocumentType> REQUIRED = List.of(ID, LIBRARY, LAB);

    private final String value;

    DocumentType(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    public static Optional<DocumentType> fromValue(String value) {
        return Arrays.stream(values()).filter(t -> t.value.equals(value)).findFirst();
    }
}
