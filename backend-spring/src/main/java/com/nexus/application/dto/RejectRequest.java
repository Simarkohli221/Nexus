package com.nexus.application.dto;

import jakarta.validation.constraints.Size;

/**
 * Optional body of {@code PUT /applications/{id}/reject}. The Node backend read {@code reason}
 * while the frontend sends {@code comment}; both are accepted, {@code reason} first.
 */
public record RejectRequest(@Size(max = 1000) String reason, @Size(max = 1000) String comment) {
}
