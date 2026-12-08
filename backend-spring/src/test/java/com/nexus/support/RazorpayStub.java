package com.nexus.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * A local HTTP server standing in for the Razorpay REST API ({@code POST /orders},
 * {@code GET /payments/{id}}, {@code POST /payments/{id}/capture}). The application's real
 * HTTP client, basic auth and parsing run against it; it is the only replaced service.
 */
public final class RazorpayStub implements AutoCloseable {

    /** Not real credentials: they only exist between the test and this stub. */
    public static final String KEY_ID = "rzp_test_StubKeyId0001";
    public static final String KEY_SECRET = "stub-only-secret-for-tests";
    public static final String WEBHOOK_SECRET = "stub-only-webhook-secret";

    public record CreatedOrder(String id, long amount, String currency, String receipt, String studentNote) {
    }

    /** A payment as Razorpay would report it. */
    public record StubPayment(String id, String orderId, long amount, String currency, String status,
                              long amountRefunded) {
        StubPayment withStatus(String newStatus) {
            return new StubPayment(id, orderId, amount, currency, newStatus, amountRefunded);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final List<CreatedOrder> orders = new CopyOnWriteArrayList<>();
    private final Map<String, StubPayment> payments = new ConcurrentHashMap<>();
    private final AtomicInteger sequence = new AtomicInteger(1000);
    private final AtomicInteger fetches = new AtomicInteger();
    private final AtomicInteger captures = new AtomicInteger();
    private final AtomicInteger unauthorized = new AtomicInteger();
    private volatile int orderFailureStatus;
    private volatile long orderAmountDelta;

    public RazorpayStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        server.createContext("/v1/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    public void reset() {
        orders.clear();
        payments.clear();
        fetches.set(0);
        captures.set(0);
        unauthorized.set(0);
        orderFailureStatus = 0;
        orderAmountDelta = 0;
    }

    public List<CreatedOrder> orders() {
        return List.copyOf(orders);
    }

    public int fetches() {
        return fetches.get();
    }

    public int captures() {
        return captures.get();
    }

    public int unauthorizedRequests() {
        return unauthorized.get();
    }

    /** Makes {@code POST /orders} answer with this HTTP status (0: normal). */
    public void failOrders(int status) {
        orderFailureStatus = status;
    }

    /** Makes created orders report a different amount than requested. */
    public void skewOrderAmounts(long delta) {
        orderAmountDelta = delta;
    }

    /** Registers a payment and returns its id. */
    public String addPayment(String orderId, long amount, String currency, String status) {
        String id = "pay_Stub" + sequence.incrementAndGet();
        payments.put(id, new StubPayment(id, orderId, amount, currency, status, 0));
        return id;
    }

    /** Registers a payment under a given id (e.g. one a webhook mentioned before the API knew it). */
    public void addPaymentWithId(String id, String orderId, long amount, String currency, String status) {
        payments.put(id, new StubPayment(id, orderId, amount, currency, status, 0));
    }

    /** Changes a payment's state as Razorpay would (e.g. "refunded" after a refund). */
    public void setStatus(String paymentId, String status) {
        StubPayment payment = payments.get(paymentId);
        long refunded = "refunded".equals(status) ? payment.amount() : payment.amountRefunded();
        payments.put(paymentId, new StubPayment(payment.id(), payment.orderId(), payment.amount(), payment.currency(),
                status, refunded));
    }

    /** The {@code X-Razorpay-Signature} Razorpay sends with a webhook body. */
    public static String webhookSignature(byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public StubPayment payment(String id) {
        return payments.get(id);
    }

    /** The checkout signature Razorpay would give the browser. */
    public static String signature(String orderId, String paymentId) {
        return signature(orderId, paymentId, KEY_SECRET);
    }

    public static String signature(String orderId, String paymentId, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        String expected = "Basic " + Base64.getEncoder()
                .encodeToString((KEY_ID + ":" + KEY_SECRET).getBytes(StandardCharsets.UTF_8));
        String body;
        try (InputStream in = exchange.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (!expected.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            unauthorized.incrementAndGet();
            send(exchange, 401, "{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"Authentication failed\"}}");
            return;
        }
        String path = exchange.getRequestURI().getPath().substring("/v1".length());
        String method = exchange.getRequestMethod();
        if ("POST".equals(method) && "/orders".equals(path)) {
            createOrder(exchange, body);
        } else if ("GET".equals(method) && path.matches("/payments/[^/]+")) {
            fetches.incrementAndGet();
            StubPayment payment = payments.get(path.substring("/payments/".length()));
            if (payment == null) {
                send(exchange, 400, "{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"id does not exist\"}}");
            } else {
                send(exchange, 200, json(payment));
            }
        } else if ("POST".equals(method) && path.matches("/payments/[^/]+/capture")) {
            captures.incrementAndGet();
            String id = path.substring("/payments/".length(), path.length() - "/capture".length());
            StubPayment payment = payments.get(id);
            JsonNode request = JSON.readTree(body);
            if (payment == null || !"authorized".equals(payment.status())
                    || request.path("amount").asLong() != payment.amount()) {
                send(exchange, 400, "{\"error\":{\"code\":\"BAD_REQUEST_ERROR\"}}");
                return;
            }
            StubPayment captured = payment.withStatus("captured");
            payments.put(id, captured);
            send(exchange, 200, json(captured));
        } else {
            send(exchange, 404, "{\"error\":{\"code\":\"NOT_FOUND\"}}");
        }
    }

    private void createOrder(HttpExchange exchange, String body) throws IOException {
        if (orderFailureStatus != 0) {
            send(exchange, orderFailureStatus, "{\"error\":{\"code\":\"SERVER_ERROR\"}}");
            return;
        }
        JsonNode request = JSON.readTree(body);
        String id = "order_Stub" + sequence.incrementAndGet();
        CreatedOrder order = new CreatedOrder(id, request.path("amount").asLong(), request.path("currency").asText(),
                request.path("receipt").asText(), request.path("notes").path("studentId").asText(null));
        orders.add(order);
        send(exchange, 200, JSON.writeValueAsString(Map.of("id", id, "entity", "order",
                "amount", order.amount() + orderAmountDelta, "amount_paid", 0, "currency", order.currency(),
                "receipt", order.receipt(), "status", "created")));
    }

    private static String json(StubPayment payment) throws IOException {
        return JSON.writeValueAsString(Map.of("id", payment.id(), "entity", "payment", "order_id", payment.orderId(),
                "amount", payment.amount(), "currency", payment.currency(), "status", payment.status(),
                "amount_refunded", payment.amountRefunded()));
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
