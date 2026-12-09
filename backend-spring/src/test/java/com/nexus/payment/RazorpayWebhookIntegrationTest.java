package com.nexus.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.support.RazorpayStub;
import com.nexus.user.Role;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Razorpay webhooks over real HTTP against PostgreSQL. Razorpay (webhook sender and API) is
 * the only replaced service.
 */
@PostgresIntegrationTest
class RazorpayWebhookIntegrationTest extends ApiTestSupport {

    private static final RazorpayStub STUB = new RazorpayStub();
    private static final ObjectMapper JSON = new ObjectMapper();

    @DynamicPropertySource
    static void razorpay(DynamicPropertyRegistry registry) {
        registry.add("nexus.payments.razorpay.base-url", STUB::baseUrl);
        registry.add("nexus.payments.razorpay.key-id", () -> RazorpayStub.KEY_ID);
        registry.add("nexus.payments.razorpay.key-secret", () -> RazorpayStub.KEY_SECRET);
        registry.add("nexus.payments.razorpay.webhook-secret", () -> RazorpayStub.WEBHOOK_SECRET);
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    private final List<String> eventIds = new ArrayList<>();
    private Actor student;
    private Actor lab;

    @BeforeEach
    void setUp() {
        STUB.reset();
        student = actor("Asha Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
    }

    @AfterEach
    void deleteEvents() {
        for (String id : eventIds) {
            jdbc.update("delete from payment_webhook_events where event_id = ?", id);
        }
    }

    // --- helpers ------------------------------------------------------------------------

    private String newEventId() {
        String id = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        eventIds.add(id);
        return id;
    }

    /** An order for 60 + 30 + 10 = 100.00 INR. */
    private String openOrder() {
        call(HttpMethod.POST, "/dues", lab, Map.of("studentId", student.id(), "libraryDue", 60, "labDue", 30,
                "feesDue", 10));
        ResponseEntity<JsonNode> order = call(HttpMethod.POST, "/payment/createOrder", student, Map.of());
        assertThat(order.getStatusCode()).isEqualTo(HttpStatus.OK);
        return order.getBody().get("order").get("id").asText();
    }

    private static byte[] paymentEvent(String type, String paymentId, String orderId, String status) {
        Map<String, Object> payment = new HashMap<>();
        payment.put("id", paymentId);
        payment.put("entity", "payment");
        payment.put("order_id", orderId);
        payment.put("amount", 10000);
        payment.put("currency", "INR");
        payment.put("status", status);
        Map<String, Object> event = Map.of("entity", "event", "account_id", "acc_Test", "event", type,
                "contains", List.of("payment"), "payload", Map.of("payment", Map.of("entity", payment)),
                "created_at", 1765000000);
        try {
            return JSON.writeValueAsBytes(event);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] refundEvent(String paymentId) {
        Map<String, Object> event = Map.of("entity", "event", "event", "refund.processed", "contains",
                List.of("refund"), "payload", Map.of("refund", Map.of("entity", Map.of("id", "rfnd_Test1",
                        "payment_id", paymentId, "amount", 10000, "currency", "INR"))));
        try {
            return JSON.writeValueAsBytes(event);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private ResponseEntity<JsonNode> deliver(byte[] body, String signature, String eventId, String bearer) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (signature != null) {
            headers.add("X-Razorpay-Signature", signature);
        }
        if (eventId != null) {
            headers.add("X-Razorpay-Event-Id", eventId);
        }
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        return rest.exchange("/payment/webhook", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> deliver(byte[] body, String eventId) {
        return deliver(body, RazorpayStub.webhookSignature(body), eventId, null);
    }

    private Map<String, Object> eventRow(String eventId) {
        return jdbc.queryForMap("select status, outcome, detail, attempts, razorpay_order_id, razorpay_payment_id "
                + "from payment_webhook_events where event_id = ?", eventId);
    }

    private Map<String, Object> dues() {
        return jdbc.queryForMap("select library_due, lab_due, fees_due, status from dues where student_id = ?",
                student.id());
    }

    private String orderStatus(String orderId) {
        return jdbc.queryForObject("select status from payments where razorpay_order_id = ?", String.class, orderId);
    }

    // --- signatures -----------------------------------------------------------------------

    @Test
    void unverifiedWebhooksAreRefusedAndChangeNothing() {
        String orderId = openOrder();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "captured");
        byte[] body = paymentEvent("payment.captured", paymentId, orderId, "captured");
        String eventId = newEventId();

        assertError(deliver(body, null, eventId, null), HttpStatus.BAD_REQUEST, "Invalid signature");
        assertError(deliver(body, "f".repeat(64), eventId, null), HttpStatus.BAD_REQUEST, "Invalid signature");
        assertError(deliver(body, RazorpayStub.signature(orderId, paymentId), eventId, null),
                HttpStatus.BAD_REQUEST, "Invalid signature");   // the checkout signature is not a webhook one
        byte[] tampered = new String(body, StandardCharsets.UTF_8).replace("10000", "1").getBytes(StandardCharsets.UTF_8);
        assertError(deliver(tampered, RazorpayStub.webhookSignature(body), eventId, null),
                HttpStatus.BAD_REQUEST, "Invalid signature");
        // A user's token is no substitute for the signature.
        assertError(deliver(body, "0".repeat(64), eventId, student.token()), HttpStatus.BAD_REQUEST,
                "Invalid signature");

        assertThat(STUB.fetches()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from payment_webhook_events where event_id = ?",
                Integer.class, eventId)).isZero();
        assertThat(orderStatus(orderId)).isEqualTo("created");
        assertThat(dues().get("status")).isEqualTo("pending");
    }

    @Test
    void eventIdIsRequired() {
        byte[] body = paymentEvent("payment.captured", "pay_X1", "order_X1", "captured");
        assertError(deliver(body, RazorpayStub.webhookSignature(body), null, null), HttpStatus.BAD_REQUEST,
                "Missing or invalid event id");
    }

    // --- processing -----------------------------------------------------------------------

    @Test
    void capturedPaymentSettlesTheOrderOnceDespiteRedelivery() {
        String orderId = openOrder();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "captured");
        byte[] body = paymentEvent("payment.captured", paymentId, orderId, "captured");
        String eventId = newEventId();

        ResponseEntity<JsonNode> first = deliver(body, eventId);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().get("status").asText()).isEqualTo("processed");
        assertThat(first.getBody().get("outcome").asText()).isEqualTo("settled");
        assertThat(orderStatus(orderId)).isEqualTo("paid");
        assertThat(dues().get("status")).isEqualTo("cleared");
        Map<String, Object> row = eventRow(eventId);
        assertThat(row.get("status")).isEqualTo("processed");
        assertThat(row.get("outcome")).isEqualTo("settled");
        assertThat(row.get("razorpay_order_id")).isEqualTo(orderId);
        assertThat(row.get("razorpay_payment_id")).isEqualTo(paymentId);

        // New dues arrive, then Razorpay redelivers the same event and sends order.paid too.
        call(HttpMethod.POST, "/dues", lab, Map.of("studentId", student.id(), "libraryDue", 25));
        ResponseEntity<JsonNode> again = deliver(body, eventId);
        assertThat(again.getBody().get("status").asText()).isEqualTo("duplicate");
        ResponseEntity<JsonNode> orderPaid = deliver(paymentEvent("order.paid", paymentId, orderId, "captured"),
                newEventId());
        assertThat(orderPaid.getBody().get("outcome").asText()).isEqualTo("already_settled");
        assertThat((BigDecimal) dues().get("library_due")).isEqualByComparingTo("25");

        // The browser's verification afterwards is harmless too.
        Map<String, Object> verify = Map.of("razorpay_order_id", orderId, "razorpay_payment_id", paymentId,
                "razorpay_signature", RazorpayStub.signature(orderId, paymentId));
        ResponseEntity<JsonNode> verified = call(HttpMethod.POST, "/payment/verify", student, verify);
        assertThat(verified.getBody().get("message").asText()).isEqualTo("Payment already verified");
        assertThat((BigDecimal) dues().get("library_due")).isEqualByComparingTo("25");
    }

    @Test
    void concurrentDeliveriesOfTheSameEventApplyOnce() throws Exception {
        String orderId = openOrder();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "captured");
        byte[] body = paymentEvent("payment.captured", paymentId, orderId, "captured");
        String eventId = newEventId();

        ExecutorService pool = Executors.newFixedThreadPool(5);
        CountDownLatch start = new CountDownLatch(1);
        List<String> statuses = new ArrayList<>();
        try {
            List<Future<ResponseEntity<JsonNode>>> results = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return deliver(body, eventId);
                }));
            }
            start.countDown();
            for (Future<ResponseEntity<JsonNode>> result : results) {
                ResponseEntity<JsonNode> response = result.get(30, TimeUnit.SECONDS);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                statuses.add(response.getBody().get("status").asText());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).filteredOn("processed"::equals).hasSize(1);
        assertThat(statuses).filteredOn("duplicate"::equals).hasSize(4);
        assertThat(dues().get("status")).isEqualTo("cleared");
    }

    @Test
    void authorizedPaymentIsCapturedThenSettled() {
        String orderId = openOrder();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "authorized");

        ResponseEntity<JsonNode> response = deliver(paymentEvent("payment.authorized", paymentId, orderId,
                "authorized"), newEventId());

        assertThat(response.getBody().get("outcome").asText()).isEqualTo("settled");
        assertThat(STUB.captures()).isEqualTo(1);
        assertThat(orderStatus(orderId)).isEqualTo("paid");
    }

    @Test
    void theEventPayloadIsNeverTrustedOverRazorpaysCurrentState() {
        String orderId = openOrder();
        // The event claims "captured" but Razorpay says the payment failed.
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "failed");
        ResponseEntity<JsonNode> response = deliver(paymentEvent("payment.captured", paymentId, orderId, "captured"),
                newEventId());
        assertThat(response.getBody().get("outcome").asText()).isEqualTo("payment_failed");
        assertThat(orderStatus(orderId)).isEqualTo("created");

        // Razorpay reports an amount that does not match the order.
        String wrong = STUB.addPayment(orderId, 500, "INR", "captured");
        String eventId = newEventId();
        assertThat(deliver(paymentEvent("payment.captured", wrong, orderId, "captured"), eventId).getBody()
                .get("outcome").asText()).isEqualTo("mismatch");
        assertThat(eventRow(eventId).get("status")).isEqualTo("ignored");
        assertThat(dues().get("status")).isEqualTo("pending");
    }

    @Test
    void unknownOrdersAndUnsupportedEventsAreAcknowledgedAndRecorded() {
        String foreign = STUB.addPayment("order_NotOurs123", 10000, "INR", "captured");
        String eventId = newEventId();
        ResponseEntity<JsonNode> unknown = deliver(paymentEvent("payment.captured", foreign, "order_NotOurs123",
                "captured"), eventId);
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unknown.getBody().get("outcome").asText()).isEqualTo("unknown_order");
        assertThat(eventRow(eventId).get("detail").toString()).contains("order_NotOurs123");

        String other = newEventId();
        ResponseEntity<JsonNode> unsupported = deliver(paymentEvent("subscription.charged", foreign,
                "order_NotOurs123", "captured"), other);
        assertThat(unsupported.getBody().get("outcome").asText()).isEqualTo("unsupported_event");
    }

    @Test
    void refundAfterSettlementMarksTheOrderAndLateEventsCannotReapplyIt() {
        String orderId = openOrder();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "captured");
        deliver(paymentEvent("payment.captured", paymentId, orderId, "captured"), newEventId());
        assertThat(dues().get("status")).isEqualTo("cleared");

        STUB.setStatus(paymentId, "refunded");
        ResponseEntity<JsonNode> refund = deliver(refundEvent(paymentId), newEventId());
        assertThat(refund.getBody().get("outcome").asText()).isEqualTo("refunded");
        assertThat(orderStatus(orderId)).isEqualTo("refunded");
        assertThat(jdbc.queryForObject("select refunded_at from payments where razorpay_order_id = ?", Object.class,
                orderId)).isNotNull();

        // A late, re-sent "captured" event (new id) arrives after the refund.
        ResponseEntity<JsonNode> late = deliver(paymentEvent("payment.captured", paymentId, orderId, "captured"),
                newEventId());
        assertThat(late.getBody().get("outcome").asText()).isEqualTo("already_refunded");
        assertThat(orderStatus(orderId)).isEqualTo("refunded");
        // Dues are not re-added automatically (staff review the refund).
        assertThat(dues().get("status")).isEqualTo("cleared");
    }

    @Test
    void outOfOrderCapturedAfterRefundNeverReducesDues() {
        String orderId = openOrder();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "captured");
        STUB.setStatus(paymentId, "refunded");

        // The refund is delivered first, then the (stale) captured event.
        ResponseEntity<JsonNode> refund = deliver(refundEvent(paymentId), newEventId());
        assertThat(refund.getBody().get("outcome").asText()).isEqualTo("refunded_unsettled");
        ResponseEntity<JsonNode> captured = deliver(paymentEvent("payment.captured", paymentId, orderId,
                "captured"), newEventId());
        assertThat(captured.getBody().get("outcome").asText()).isEqualTo("refunded_unsettled");

        assertThat(orderStatus(orderId)).isEqualTo("created");
        assertThat(dues().get("status")).isEqualTo("pending");
        assertThat((BigDecimal) dues().get("library_due")).isEqualByComparingTo("60");
    }

    @Test
    void providerOutageFailsTheDeliverySoRazorpayRetriesIt() {
        String orderId = openOrder();
        String paymentId = "pay_NotYetVisible1";   // the API does not know it yet: fetch fails
        byte[] body = paymentEvent("payment.captured", paymentId, orderId, "captured");
        String eventId = newEventId();

        ResponseEntity<JsonNode> failed = deliver(body, eventId);
        assertError(failed, HttpStatus.INTERNAL_SERVER_ERROR, "Webhook processing failed");
        assertThat(eventRow(eventId).get("status")).isEqualTo("failed");
        assertThat(orderStatus(orderId)).isEqualTo("created");

        // Razorpay retries the same event once the payment is visible: it is processed this time.
        STUB.addPaymentWithId(paymentId, orderId, 10000, "INR", "captured");
        ResponseEntity<JsonNode> retried = deliver(body, eventId);
        assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(retried.getBody().get("outcome").asText()).isEqualTo("settled");
        Map<String, Object> row = eventRow(eventId);
        assertThat(row.get("status")).isEqualTo("processed");
        assertThat(row.get("attempts")).isEqualTo(2);
    }

    @Test
    void failedPaymentLeavesTheOrderOpenForAnotherAttempt() {
        String orderId = openOrder();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "failed");
        ResponseEntity<JsonNode> response = deliver(paymentEvent("payment.failed", paymentId, orderId, "failed"),
                newEventId());
        assertThat(response.getBody().get("outcome").asText()).isEqualTo("payment_failed");
        assertThat(orderStatus(orderId)).isEqualTo("created");

        String retry = STUB.addPayment(orderId, 10000, "INR", "captured");
        assertThat(deliver(paymentEvent("payment.captured", retry, orderId, "captured"), newEventId()).getBody()
                .get("outcome").asText()).isEqualTo("settled");
    }
}
