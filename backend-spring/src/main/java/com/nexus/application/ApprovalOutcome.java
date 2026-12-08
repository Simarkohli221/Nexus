package com.nexus.application;

import com.nexus.application.dto.ApplicationResponse;

/**
 * Result of an approve request. An AI auto-rejection is committed like any other
 * decision, so it is a result rather than an exception (which would roll it back).
 */
public record ApprovalOutcome(boolean autoRejected, ApplicationResponse application) {
}
