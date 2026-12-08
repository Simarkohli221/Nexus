package com.nexus.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The parts of the Razorpay REST API the payment flow needs: create an order, fetch a
 * payment, capture an authorized payment, and check a checkout signature.
 *
 * <p>Calls use HTTP basic auth with the key id and secret. Neither the secret nor response
 * bodies are logged or put into exception messages.
 */
@Component
public class RazorpayClient {

    static final Pattern ORDER_ID = Pattern.compile("order_[A-Za-z0-9]{1,40}");
    static final Pattern PAYMENT_ID = Pattern.compile("pay_[A-Za-z0-9]{1,40}");
    private static final Pattern SIGNATURE = Pattern.compile("[0-9a-fA-F]{64}");

    private final PaymentProperties.Razorpay properties;
    private final RestClient client;

    public RazorpayClient(PaymentProperties paymentProperties) {
        this.properties = paymentProperties.razorpay();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build());
        factory.setReadTimeout(properties.readTimeout());
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.baseUrl()).requestFactory(factory)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
        if (properties.isConfigured()) {
            String credentials = properties.keyId() + ":" + properties.keySecret();
            builder.defaultHeader(HttpHeaders.AUTHORIZATION,
                    "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        this.client = builder.build();
    }

    public String keyId() {
        return properties.keyId();
    }

    /** POST /orders. */
    public RazorpayOrder createOrder(long amountInSubunits, String currency, String receipt,
                                     Map<String, String> notes) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amountInSubunits);
        body.put("currency", currency);
        body.put("receipt", receipt);
        body.put("notes", notes);
        JsonNode json = call("create order", () -> client.post().uri("/orders")
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class));
        RazorpayOrder order = new RazorpayOrder(text(json, "id"), json.path("amount").asLong(-1),
                text(json, "currency"), text(json, "receipt"), text(json, "status"));
        if (order.id() == null || !ORDER_ID.matcher(order.id()).matches()) {
            throw new RazorpayException("Razorpay returned an order without a valid id");
        }
        return order;
    }

    /** GET /payments/{id}. */
    public RazorpayPayment fetchPayment(String paymentId) {
        requireFormat(PAYMENT_ID, paymentId);
        JsonNode json = call("fetch payment", () -> client.get().uri("/payments/{id}", paymentId)
                .retrieve().body(JsonNode.class));
        return payment(json);
    }

    /** POST /payments/{id}/capture, for a payment that is only authorized. */
    public RazorpayPayment capture(String paymentId, long amountInSubunits, String currency) {
        requireFormat(PAYMENT_ID, paymentId);
        Map<String, Object> body = Map.of("amount", amountInSubunits, "currency", currency);
        JsonNode json = call("capture payment", () -> client.post().uri("/payments/{id}/capture", paymentId)
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class));
        return payment(json);
    }

    /**
     * Checks a checkout signature: HMAC-SHA256 of {@code orderId|paymentId} with the key secret,
     * compared in constant time.
     */
    public boolean isValidSignature(String orderId, String paymentId, String signature) {
        if (!properties.isConfigured() || orderId == null || paymentId == null || signature == null
                || !ORDER_ID.matcher(orderId).matches() || !PAYMENT_ID.matcher(paymentId).matches()
                || !SIGNATURE.matcher(signature).matches()) {
            return false;
        }
        byte[] expected = HexFormat.of().formatHex(hmac(orderId + "|" + paymentId)).getBytes(StandardCharsets.US_ASCII);
        byte[] actual = signature.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, actual);
    }

    /**
     * Checks a webhook's {@code X-Razorpay-Signature}: HMAC-SHA256 of the exact raw request body
     * with the webhook secret (not the API key secret), compared in constant time.
     */
    public boolean isValidWebhookSignature(byte[] rawBody, String signature) {
        if (!properties.hasWebhookSecret() || rawBody == null || signature == null
                || !SIGNATURE.matcher(signature.trim()).matches()) {
            return false;
        }
        byte[] expected = HexFormat.of().formatHex(hmac(properties.webhookSecret(), rawBody))
                .getBytes(StandardCharsets.US_ASCII);
        byte[] actual = signature.trim().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, actual);
    }

    private byte[] hmac(String payload) {
        return hmac(properties.keySecret(), payload.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmac(String secret, byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    private JsonNode call(String operation, java.util.function.Supplier<JsonNode> request) {
        if (!properties.isConfigured()) {
            throw new RazorpayException("Razorpay keys are not configured");
        }
        try {
            JsonNode json = request.get();
            if (json == null || !json.isObject()) {
                throw new RazorpayException("Razorpay " + operation + ": empty response");
            }
            return json;
        } catch (RestClientResponseException ex) {
            throw new RazorpayException("Razorpay " + operation + " failed with HTTP " + ex.getStatusCode().value());
        } catch (RestClientException ex) {
            throw new RazorpayException("Razorpay " + operation + " failed: " + ex.getClass().getSimpleName(), ex);
        }
    }

    private static RazorpayPayment payment(JsonNode json) {
        return new RazorpayPayment(text(json, "id"), text(json, "order_id"), json.path("amount").asLong(-1),
                text(json, "currency"), text(json, "status"), json.path("amount_refunded").asLong(0));
    }

    private static void requireFormat(Pattern pattern, String value) {
        if (value == null || !pattern.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid Razorpay id");
        }
    }

    private static String text(JsonNode json, String field) {
        JsonNode node = json.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    /** The order fields used by the payment flow. */
    public record RazorpayOrder(String id, long amount, String currency, String receipt, String status) {
    }

    /** The payment fields used by verification. {@code status}: created, authorized, captured, refunded or failed. */
    public record RazorpayPayment(String id, String orderId, long amount, String currency, String status,
                                  long amountRefunded) {
    }
}
