package com.nexus.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Simulated payments, enabled explicitly with the dev profile alone and no Razorpay keys.
 * No external service is involved.
 */
@PostgresIntegrationTest
class MockPaymentIntegrationTest extends ApiTestSupport {

    @DynamicPropertySource
    static void mockPayments(DynamicPropertyRegistry registry) {
        registry.add("nexus.payments.mock-enabled", () -> "true");
    }

    private Actor student;
    private Actor otherStudent;
    private Actor lab;

    @BeforeEach
    void setUp() {
        student = actor("Asha Student", Role.STUDENT);
        otherStudent = actor("Ravi Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
        call(HttpMethod.POST, "/dues", lab, Map.of("studentId", student.id(), "libraryDue", 70, "feesDue", 30));
    }

    @Test
    void mockOrderIsVerifiedOnlyThroughTheMockPathOfItsOwner() {
        ResponseEntity<JsonNode> created = call(HttpMethod.POST, "/payment/createOrder", student,
                Map.of("amount", 1, "studentId", student.id()));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody().get("mock").asBoolean()).isTrue();
        assertThat(created.getBody().get("key").isNull()).isTrue();
        JsonNode order = created.getBody().get("order");
        assertThat(order.get("amount").asLong()).isEqualTo(10000);
        String orderId = order.get("id").asText();
        assertThat(jdbc.queryForObject("select provider from payments where razorpay_order_id = ?", String.class,
                orderId)).isEqualTo("mock");

        // Without the mock flag (e.g. a forged Razorpay callback) it is refused.
        assertError(call(HttpMethod.POST, "/payment/verify", student,
                        Map.of("razorpay_order_id", orderId, "razorpay_payment_id", "pay_Fake1",
                                "razorpay_signature", "0".repeat(64))),
                HttpStatus.BAD_REQUEST, "Payment verification failed");
        assertError(call(HttpMethod.POST, "/payment/verify", otherStudent,
                Map.of("mock", true, "razorpay_order_id", orderId)), HttpStatus.NOT_FOUND, "Payment order not found");

        ResponseEntity<JsonNode> verified = call(HttpMethod.POST, "/payment/verify", student,
                Map.of("mock", true, "razorpay_order_id", orderId));
        assertThat(verified.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verified.getBody().get("dues").get("status").asText()).isEqualTo("cleared");
        assertThat(verified.getBody().get("payment").get("provider").asText()).isEqualTo("mock");
        assertThat(verified.getBody().get("payment").get("paymentId").asText()).startsWith("pay_mock");

        ResponseEntity<JsonNode> replay = call(HttpMethod.POST, "/payment/verify", student,
                Map.of("mock", true, "razorpay_order_id", orderId));
        assertThat(replay.getBody().get("message").asText()).isEqualTo("Payment already verified");
    }
}
