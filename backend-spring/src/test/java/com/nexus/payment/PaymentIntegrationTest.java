package com.nexus.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.support.RazorpayStub;
import com.nexus.user.Role;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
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
 * Razorpay payments over real HTTP against PostgreSQL. Only Razorpay itself is replaced, by
 * {@link RazorpayStub}; the application's HTTP client, signature check, locking and dues
 * updates are the real ones.
 */
@PostgresIntegrationTest
class PaymentIntegrationTest extends ApiTestSupport {

    private static final RazorpayStub STUB = new RazorpayStub();

    @DynamicPropertySource
    static void razorpay(DynamicPropertyRegistry registry) {
        registry.add("nexus.payments.razorpay.base-url", STUB::baseUrl);
        registry.add("nexus.payments.razorpay.key-id", () -> RazorpayStub.KEY_ID);
        registry.add("nexus.payments.razorpay.key-secret", () -> RazorpayStub.KEY_SECRET);
        registry.add("nexus.payments.mock-enabled", () -> "false");
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    private Actor student;
    private Actor otherStudent;
    private Actor lab;

    @BeforeEach
    void setUp() {
        STUB.reset();
        student = actor("Asha Student", Role.STUDENT);
        otherStudent = actor("Ravi Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
    }

    // --- helpers ------------------------------------------------------------------------

    private void setDues(Actor who, String library, String labDue, String fees) {
        ResponseEntity<JsonNode> response = call(HttpMethod.POST, "/dues", lab,
                Map.of("studentId", who.id(), "libraryDue", library, "labDue", labDue, "feesDue", fees));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<JsonNode> createOrder(Actor who, String path) {
        // The client's amount and studentId are sent as the React app does, and must be ignored.
        return call(HttpMethod.POST, path, who, Map.of("amount", 100, "studentId", otherStudent.id()));
    }

    private JsonNode order(Actor who) {
        ResponseEntity<JsonNode> response = createOrder(who, "/payment/createOrder");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().get("order");
    }

    private ResponseEntity<JsonNode> verify(Actor who, String orderId, String paymentId, String signature) {
        Map<String, Object> body = new HashMap<>();
        body.put("razorpay_order_id", orderId);
        body.put("razorpay_payment_id", paymentId);
        body.put("razorpay_signature", signature);
        body.put("studentId", who.id());
        return call(HttpMethod.POST, "/payment/verify", who, body);
    }

    private ResponseEntity<JsonNode> verifySigned(Actor who, String orderId, String paymentId) {
        return verify(who, orderId, paymentId, RazorpayStub.signature(orderId, paymentId));
    }

    private Map<String, Object> duesRow(Actor who) {
        return jdbc.queryForMap("select library_due, lab_due, fees_due, status from dues where student_id = ?",
                who.id());
    }

    private Map<String, Object> paymentRow(String orderId) {
        return jdbc.queryForMap("select student_id, razorpay_payment_id, amount, library_amount, lab_amount, "
                + "fees_amount, currency, status, provider, paid_at from payments where razorpay_order_id = ?", orderId);
    }

    // --- create order -------------------------------------------------------------------

    @Test
    void orderNeedsNoRequestBodyWhateverTheContentType() {
        setDues(student, "40", "0", "0");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(student.token());
        ResponseEntity<JsonNode> noBody = rest.exchange("/payment/create-order", HttpMethod.POST,
                new HttpEntity<>(headers), JsonNode.class);
        assertThat(noBody.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(noBody.getBody().get("order").get("amount").asLong()).isEqualTo(4000);

        headers.setContentType(MediaType.TEXT_PLAIN);
        ResponseEntity<JsonNode> textBody = rest.exchange("/payment/create-order", HttpMethod.POST,
                new HttpEntity<>("", headers), JsonNode.class);
        assertThat(textBody.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Staff are refused by role, not by the request format.
        HttpHeaders staff = new HttpHeaders();
        staff.setBearerAuth(lab.token());
        staff.setContentType(MediaType.TEXT_PLAIN);
        assertThat(rest.exchange("/payment/create-order", HttpMethod.POST, new HttpEntity<>(staff), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void orderAmountComesFromTheDuesNotTheClient() {
        setDues(student, "100.50", "20", "0.25");

        ResponseEntity<JsonNode> response = createOrder(student, "/payment/create-order");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.get("message").asText()).isEqualTo("Order created");
        assertThat(body.get("key").asText()).isEqualTo(RazorpayStub.KEY_ID);
        assertThat(body.get("mock").asBoolean()).isFalse();
        JsonNode order = body.get("order");
        assertThat(order.get("amount").asLong()).isEqualTo(12075);
        assertThat(order.get("currency").asText()).isEqualTo("INR");
        assertThat(order.get("status").asText()).isEqualTo("created");

        assertThat(STUB.orders()).hasSize(1);
        RazorpayStub.CreatedOrder sent = STUB.orders().get(0);
        assertThat(sent.id()).isEqualTo(order.get("id").asText());
        assertThat(sent.amount()).isEqualTo(12075);
        assertThat(sent.currency()).isEqualTo("INR");
        assertThat(sent.receipt()).isEqualTo(order.get("receipt").asText()).startsWith("rcpt_");
        assertThat(sent.studentNote()).isEqualTo(student.id());
        assertThat(STUB.unauthorizedRequests()).isZero();

        Map<String, Object> row = paymentRow(sent.id());
        assertThat(row.get("student_id")).isEqualTo(student.id());
        assertThat((BigDecimal) row.get("amount")).isEqualByComparingTo("120.75");
        assertThat((BigDecimal) row.get("library_amount")).isEqualByComparingTo("100.50");
        assertThat((BigDecimal) row.get("lab_amount")).isEqualByComparingTo("20");
        assertThat((BigDecimal) row.get("fees_amount")).isEqualByComparingTo("0.25");
        assertThat(row.get("status")).isEqualTo("created");
        assertThat(row.get("provider")).isEqualTo("razorpay");
    }

    @Test
    void repeatedOrderRequestsReuseTheOpenOrderUntilTheDuesChange() {
        setDues(student, "50", "0", "0");
        String first = order(student).get("id").asText();
        String second = order(student).get("id").asText();
        assertThat(second).isEqualTo(first);
        assertThat(STUB.orders()).hasSize(1);

        setDues(student, "80", "0", "0");
        JsonNode third = order(student);
        assertThat(third.get("id").asText()).isNotEqualTo(first);
        assertThat(third.get("amount").asLong()).isEqualTo(8000);
        assertThat(STUB.orders()).hasSize(2);
    }

    @Test
    void ordersRequireOutstandingDuesAndAStudent() {
        assertError(createOrder(student, "/payment/createOrder"), HttpStatus.BAD_REQUEST, "No pending dues to pay");
        setDues(student, "0", "0", "0");
        assertError(createOrder(student, "/payment/createOrder"), HttpStatus.BAD_REQUEST, "No pending dues to pay");
        assertError(createOrder(lab, "/payment/createOrder"), HttpStatus.FORBIDDEN, "Only students can pay dues");
        assertThat(createOrder(null, "/payment/createOrder").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(STUB.orders()).isEmpty();
    }

    @Test
    void providerFailuresAreReportedAndNothingIsRecorded() {
        setDues(student, "10", "0", "0");
        STUB.failOrders(500);
        assertError(createOrder(student, "/payment/createOrder"), HttpStatus.BAD_GATEWAY,
                "Payment provider unavailable, please try again");

        STUB.failOrders(0);
        STUB.skewOrderAmounts(1);
        assertError(createOrder(student, "/payment/createOrder"), HttpStatus.BAD_GATEWAY,
                "Payment provider returned an unexpected order");
        assertThat(jdbc.queryForObject("select count(*) from payments where student_id = ?", Integer.class,
                student.id())).isZero();
    }

    // --- verify -------------------------------------------------------------------------

    @Test
    void capturedPaymentClearsDuesOnceAndReplaysAreIdempotent() {
        setDues(student, "100", "20", "5");
        JsonNode order = order(student);
        String orderId = order.get("id").asText();
        String paymentId = STUB.addPayment(orderId, 12500, "INR", "captured");

        ResponseEntity<JsonNode> response = verifySigned(student, orderId, paymentId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("message").asText()).isEqualTo("Payment successful, dues cleared");
        assertThat(response.getBody().get("dues").get("status").asText()).isEqualTo("cleared");
        assertThat(response.getBody().get("payment").get("status").asText()).isEqualTo("paid");
        assertThat(response.getBody().get("payment").get("paymentId").asText()).isEqualTo(paymentId);
        assertThat(duesRow(student).get("status")).isEqualTo("cleared");
        Map<String, Object> row = paymentRow(orderId);
        assertThat(row.get("status")).isEqualTo("paid");
        assertThat(row.get("razorpay_payment_id")).isEqualTo(paymentId);
        assertThat(row.get("paid_at")).isNotNull();

        // New dues arrive; replaying the old verification must not reduce them.
        setDues(student, "30", "0", "0");
        ResponseEntity<JsonNode> replay = verifySigned(student, orderId, paymentId);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getBody().get("message").asText()).isEqualTo("Payment already verified");
        assertThat((BigDecimal) duesRow(student).get("library_due")).isEqualByComparingTo("30");

        // A different payment for an already paid order is refused.
        String other = STUB.addPayment(orderId, 12500, "INR", "captured");
        assertError(verifySigned(student, orderId, other), HttpStatus.CONFLICT, "This order has already been paid");
    }

    @Test
    void authorizedPaymentIsCapturedBeforeTheDuesChange() {
        setDues(student, "0", "40", "0");
        String orderId = order(student).get("id").asText();
        String paymentId = STUB.addPayment(orderId, 4000, "INR", "authorized");

        ResponseEntity<JsonNode> response = verifySigned(student, orderId, paymentId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(STUB.captures()).isEqualTo(1);
        assertThat(STUB.payment(paymentId).status()).isEqualTo("captured");
        assertThat(duesRow(student).get("status")).isEqualTo("cleared");
    }

    @Test
    void forgedOrMismatchedPaymentsNeverTouchTheDues() {
        setDues(student, "100", "0", "0");
        String orderId = order(student).get("id").asText();
        String goodPayment = STUB.addPayment(orderId, 10000, "INR", "captured");

        // Wrong signature: rejected before Razorpay is even asked.
        assertError(verify(student, orderId, goodPayment, RazorpayStub.signature(orderId, goodPayment, "wrong-secret")),
                HttpStatus.BAD_REQUEST, "Payment verification failed");
        assertError(verify(student, orderId, goodPayment, "not-a-signature"),
                HttpStatus.BAD_REQUEST, "Payment verification failed");
        assertError(verify(student, orderId, goodPayment, null), HttpStatus.BAD_REQUEST, "Payment verification failed");
        assertThat(STUB.fetches()).isZero();

        // Valid signatures, but Razorpay reports something else.
        String otherOrderPayment = STUB.addPayment("order_SomeoneElse1", 10000, "INR", "captured");
        assertError(verifySigned(student, orderId, otherOrderPayment), HttpStatus.BAD_REQUEST,
                "Payment verification failed");
        String underpaid = STUB.addPayment(orderId, 100, "INR", "captured");
        assertError(verifySigned(student, orderId, underpaid), HttpStatus.BAD_REQUEST, "Payment verification failed");
        String failed = STUB.addPayment(orderId, 10000, "INR", "failed");
        assertError(verifySigned(student, orderId, failed), HttpStatus.BAD_REQUEST, "Payment not completed");
        assertError(verifySigned(student, orderId, "pay_DoesNotExist1"), HttpStatus.BAD_GATEWAY,
                "Payment provider unavailable, please try again");

        // The mock path cannot be used on a real order.
        Map<String, Object> mock = Map.of("mock", true, "razorpay_order_id", orderId);
        assertError(call(HttpMethod.POST, "/payment/verify", student, mock), HttpStatus.BAD_REQUEST,
                "Payment verification failed");

        assertThat((BigDecimal) duesRow(student).get("library_due")).isEqualByComparingTo("100");
        assertThat(paymentRow(orderId).get("status")).isEqualTo("created");

        // The genuine payment still goes through afterwards.
        assertThat(verifySigned(student, orderId, goodPayment).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void studentsCannotVerifyOrdersTheyDoNotOwn() {
        setDues(student, "10", "0", "0");
        String orderId = order(student).get("id").asText();
        String paymentId = STUB.addPayment(orderId, 1000, "INR", "captured");

        assertError(verifySigned(otherStudent, orderId, paymentId), HttpStatus.NOT_FOUND, "Payment order not found");
        assertError(verifySigned(student, "order_Unknown123", paymentId), HttpStatus.NOT_FOUND,
                "Payment order not found");
        assertError(verifySigned(lab, orderId, paymentId), HttpStatus.FORBIDDEN, "Only students can pay dues");
        assertError(call(HttpMethod.POST, "/payment/verify", student, Map.of("studentId", student.id())),
                HttpStatus.BAD_REQUEST, "razorpay_order_id is required");
        assertThat(duesRow(student).get("status")).isEqualTo("pending");
    }

    @Test
    void concurrentVerificationsApplyThePaymentExactlyOnce() throws Exception {
        setDues(student, "60", "30", "10");
        String orderId = order(student).get("id").asText();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "captured");
        // Other dues added after the order: they must survive (deducted once, not several times).
        setDues(student, "160", "30", "10");

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<String> messages = new ArrayList<>();
        try {
            List<Future<ResponseEntity<JsonNode>>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return verifySigned(student, orderId, paymentId);
                }));
            }
            start.countDown();
            for (Future<ResponseEntity<JsonNode>> result : results) {
                ResponseEntity<JsonNode> response = result.get(30, TimeUnit.SECONDS);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                messages.add(response.getBody().get("message").asText());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(messages).filteredOn("Payment successful, dues cleared"::equals).hasSize(1);
        assertThat(messages).filteredOn("Payment already verified"::equals).hasSize(threads - 1);
        Map<String, Object> dues = duesRow(student);
        assertThat((BigDecimal) dues.get("library_due")).isEqualByComparingTo("100");
        assertThat((BigDecimal) dues.get("lab_due")).isEqualByComparingTo("0");
        assertThat((BigDecimal) dues.get("fees_due")).isEqualByComparingTo("0");
        assertThat(dues.get("status")).isEqualTo("pending");
    }

    @Test
    void duesLoweredAfterTheOrderNeverGoNegative() {
        setDues(student, "50", "50", "0");
        String orderId = order(student).get("id").asText();
        String paymentId = STUB.addPayment(orderId, 10000, "INR", "captured");
        setDues(student, "20", "50", "0");

        ResponseEntity<JsonNode> response = verifySigned(student, orderId, paymentId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> dues = duesRow(student);
        assertThat((BigDecimal) dues.get("library_due")).isEqualByComparingTo("0");
        assertThat((BigDecimal) dues.get("lab_due")).isEqualByComparingTo("0");
        assertThat(dues.get("status")).isEqualTo("cleared");
    }

    @Test
    void paidDuesUnblockTheApprovalWorkflow() {
        String applicationId = pendingApplication(student);
        setDues(student, "25", "0", "0");
        assertError(call(HttpMethod.PUT, "/applications/" + applicationId + "/approve", lab, null),
                HttpStatus.BAD_REQUEST, "Clear pending dues before approval");

        String orderId = order(student).get("id").asText();
        String paymentId = STUB.addPayment(orderId, 2500, "INR", "captured");
        assertThat(verifySigned(student, orderId, paymentId).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(call(HttpMethod.PUT, "/applications/" + applicationId + "/approve", lab, null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }
}
