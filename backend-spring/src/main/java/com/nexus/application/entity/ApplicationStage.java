package com.nexus.application.entity;

import com.fasterxml.jackson.annotation.JsonValue;
import com.nexus.user.Role;
import java.util.Arrays;
import java.util.Optional;

/**
 * Approval stage: lab -> hod -> principal -> completed.
 */
public enum ApplicationStage {
    LAB("lab", Role.LAB),
    HOD("hod", Role.HOD),
    PRINCIPAL("principal", Role.PRINCIPAL),
    COMPLETED("completed", null);

    private final String value;
    private final Role reviewer;

    ApplicationStage(String value, Role reviewer) {
        this.value = value;
        this.reviewer = reviewer;
    }

    @JsonValue
    public String value() {
        return value;
    }

    /** The only role allowed to approve or reject at this stage; none once completed. */
    public Optional<Role> reviewer() {
        return Optional.ofNullable(reviewer);
    }

    /** The stage after an approval at this one. */
    public ApplicationStage next() {
        return switch (this) {
            case LAB -> HOD;
            case HOD -> PRINCIPAL;
            case PRINCIPAL, COMPLETED -> COMPLETED;
        };
    }

    /** The stage whose queue a staff role reviews; empty for students. */
    public static Optional<ApplicationStage> reviewedBy(Role role) {
        return Arrays.stream(values()).filter(s -> s.reviewer != null && s.reviewer == role).findFirst();
    }

    public static Optional<ApplicationStage> fromValue(String value) {
        return Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst();
    }
}
