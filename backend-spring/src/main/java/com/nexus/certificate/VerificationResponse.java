package com.nexus.certificate;

import java.time.Instant;

/**
 * Public verification result. Field names match the Node response ({@code valid},
 * {@code studentName}, {@code email}, {@code applicationId}, {@code status}); the name and
 * email are masked because this endpoint needs no login.
 */
public record VerificationResponse(
        boolean valid,
        String studentName,
        String email,
        String applicationId,
        String status,
        Instant approvedAt,
        String issuedBy) {
}
