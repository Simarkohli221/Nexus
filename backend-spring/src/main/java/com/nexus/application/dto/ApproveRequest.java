package com.nexus.application.dto;

import jakarta.validation.constraints.Size;

/**
 * Optional body of {@code PUT /applications/{id}/approve}. The frontend sends {@code {comment}}.
 */
public record ApproveRequest(@Size(max = 1000) String comment) {
}
