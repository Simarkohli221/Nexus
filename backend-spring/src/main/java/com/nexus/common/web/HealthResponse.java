package com.nexus.common.web;

import java.time.Instant;

/**
 * Body of {@code GET /api/health}.
 */
public record HealthResponse(String status, String service, String database, Instant timestamp) {
}
