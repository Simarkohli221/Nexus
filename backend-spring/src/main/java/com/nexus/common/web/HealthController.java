package com.nexus.common.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public liveness/readiness endpoint: {@code GET /api/health}.
 * Returns 200 when the database is reachable, 503 otherwise.
 */
@Tag(name = "Health")
@PublicEndpoint
@RestController
@RequiredArgsConstructor
public class HealthController {

    static final String SERVICE_NAME = "nexus-backend";

    private final DatabaseHealthService databaseHealthService;

    @Operation(summary = "Service and database health")
    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        boolean databaseUp = databaseHealthService.isDatabaseUp();
        HealthResponse body = new HealthResponse(
                databaseUp ? "UP" : "DOWN",
                SERVICE_NAME,
                databaseUp ? "UP" : "DOWN",
                Instant.now());
        return ResponseEntity.status(databaseUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }
}
