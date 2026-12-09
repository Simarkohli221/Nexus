package com.nexus.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.common.exception.ErrorResponse;
import com.nexus.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Real HTTP calls against the running server (port random, context path /api).
 */
@PostgresIntegrationTest
class HealthEndpointIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void healthReportsUpWithDatabase() {
        ResponseEntity<HealthResponse> response = rest.getForEntity("/health", HealthResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("UP");
        assertThat(response.getBody().database()).isEqualTo("UP");
        assertThat(response.getBody().service()).isEqualTo("nexus-backend");
    }

    @Test
    void unknownEndpointReturnsMessageBody() {
        ResponseEntity<ErrorResponse> response = rest.getForEntity("/does-not-exist", ErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Not found");
    }

    @Test
    void openApiSpecIsServed() {
        ResponseEntity<String> response = rest.getForEntity("/v3/api-docs", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("NEXUS API").contains("bearerAuth").contains("/health");
    }
}
