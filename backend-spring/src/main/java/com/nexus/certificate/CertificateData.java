package com.nexus.certificate;

import java.time.Instant;
import java.util.List;

/**
 * Everything printed on a certificate.
 *
 * @param approvals the lab, HOD and principal approvals, in order
 */
public record CertificateData(
        String applicationId,
        String studentName,
        String studentEmail,
        String status,
        Instant approvedAt,
        Instant issuedAt,
        List<Approval> approvals,
        String verificationUrl) {

    public record Approval(String role, Instant at) {
    }
}
