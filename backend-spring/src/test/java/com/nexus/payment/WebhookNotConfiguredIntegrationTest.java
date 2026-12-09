package com.nexus.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.support.RazorpayStub;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Without NEXUS_RAZORPAY_WEBHOOK_SECRET every webhook is refused, whatever it carries. */
@PostgresIntegrationTest
class WebhookNotConfiguredIntegrationTest extends ApiTestSupport {

    @Test
    void webhooksAreRefusedWhenNoSecretIsConfigured() {
        byte[] body = "{\"event\":\"payment.captured\"}".getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-Razorpay-Signature", RazorpayStub.webhookSignature(body));
        headers.add("X-Razorpay-Event-Id", "evt_NotConfigured1");

        ResponseEntity<JsonNode> response = rest.exchange("/payment/webhook", HttpMethod.POST,
                new HttpEntity<>(body, headers), JsonNode.class);

        assertError(response, HttpStatus.SERVICE_UNAVAILABLE, "Webhook not configured");
        assertThat(jdbc.queryForObject("select count(*) from payment_webhook_events where event_id = ?",
                Integer.class, "evt_NotConfigured1")).isZero();
    }
}
