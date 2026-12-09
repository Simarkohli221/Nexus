package com.nexus.application.entity;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Optional;

/**
 * State of one document's OCR + AI analysis.
 */
public enum AnalysisStatus {
    /** Not analysed yet (for example a document migrated from the Node backend). */
    PENDING("pending"),
    /** Text was extracted and the AI returned a valid analysis. */
    COMPLETED("completed"),
    /** The file is valid but no readable text was found; recorded as an issue for reviewers. */
    UNREADABLE("unreadable"),
    /** OCR or the AI provider failed. Blocks approval until the document is re-analysed. */
    FAILED("failed");

    private final String value;

    AnalysisStatus(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    /** Whether reviewers may rely on this analysis when approving. */
    public boolean isSettled() {
        return this == COMPLETED || this == UNREADABLE;
    }

    public static Optional<AnalysisStatus> fromValue(String value) {
        return Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst();
    }
}
