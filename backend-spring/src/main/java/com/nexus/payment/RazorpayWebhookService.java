package com.nexus.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.payment.RazorpayClient.RazorpayPayment;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Razorpay webhooks ({@code POST /api/payment/webhook}).
 *
 * <ol>
 *   <li>The signature over the exact raw body is checked with the webhook secret; anything
 *       unverified is refused and not recorded.</li>
 *   <li>The event id is claimed in {@code payment_webhook_events}: a redelivered or
 *       concurrently delivered event is processed once (a failed one may be retried).</li>
 *   <li>The event only says <em>which</em> payment to look at. Its current state is fetched
 *       from the Razorpay API and reconciled with our order, so events arriving out of order
 *       (a late "captured" after a refund, say) cannot apply stale state.</li>
 *   <li>Dues change only through {@link PaymentSettlement}, exactly once per order.</li>
 * </ol>
 */
@Slf4j
@Service
public class RazorpayWebhookService {

    static final Set<String> PAYMENT_EVENTS = Set.of("payment.authorized", "payment.captured", "payment.failed",
            "order.paid", "payment.refunded", "refund.processed", "refund.created");
    private static final Pattern EVENT_ID = Pattern.compile("[A-Za-z0-9_\\-]{1,64}");
    /** A delivery stuck in "processing" this long (crashed instance) may be claimed again. */
    private static final Duration STALE_CLAIM = Duration.ofMinutes(5);

    /** HTTP answer to Razorpay: 2xx stops redelivery. */
    public record Result(String eventId, String status, String outcome) {
    }

    private record Processed(String status, String outcome, String detail) {
        static Processed done(String outcome, String detail) {
            return new Processed("processed", outcome, detail);
        }

        static Processed ignored(String outcome, String detail) {
            return new Processed("ignored", outcome, detail);
        }
    }

    private final RazorpayClient razorpay;
    private final PaymentProperties properties;
    private final PaymentRepository payments;
    private final PaymentSettlement settlement;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TransactionTemplate tx;

    public RazorpayWebhookService(RazorpayClient razorpay, PaymentProperties properties, PaymentRepository payments,
                                  PaymentSettlement settlement, JdbcTemplate jdbc, ObjectMapper mapper, Clock clock,
                                  PlatformTransactionManager transactionManager) {
        this.razorpay = razorpay;
        this.properties = properties;
        this.payments = payments;
        this.settlement = settlement;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Result handle(byte[] rawBody, String signature, String eventIdHeader) {
        if (!properties.razorpay().hasWebhookSecret() || !properties.razorpay().isConfigured()) {
            log.error("Razorpay webhook received but NEXUS_RAZORPAY_WEBHOOK_SECRET (and the API keys) are not "
                    + "configured: refused");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Webhook not configured");
        }
        if (!razorpay.isValidWebhookSignature(rawBody, signature)) {
            log.warn("Rejected Razorpay webhook with an invalid or missing signature");
            throw ApiException.badRequest("Invalid signature");
        }
        // Verified: from here on the content is Razorpay's.
        JsonNode event;
        try {
            event = mapper.readTree(rawBody);
        } catch (IOException ex) {
            throw ApiException.badRequest("Malformed webhook body");
        }
        String eventId = eventIdHeader == null ? "" : eventIdHeader.trim();
        if (!EVENT_ID.matcher(eventId).matches()) {
            throw ApiException.badRequest("Missing or invalid event id");
        }
        String type = event.path("event").asText("");
        JsonNode paymentEntity = event.path("payload").path("payment").path("entity");
        JsonNode refundEntity = event.path("payload").path("refund").path("entity");
        String paymentId = firstText(paymentEntity.path("id"), refundEntity.path("payment_id"));
        String orderId = firstText(paymentEntity.path("order_id"), event.path("payload").path("order")
                .path("entity").path("id"));

        if (!claim(eventId, type, orderId, paymentId)) {
            log.info("Razorpay webhook {} ({}) already handled", eventId, type);
            return new Result(eventId, "duplicate", null);
        }
        Processed processed;
        try {
            processed = process(type, paymentId);
        } catch (RuntimeException ex) {
            String detail = ex instanceof RazorpayException ? ex.getMessage() : ex.getClass().getSimpleName();
            record(eventId, "failed", "error", detail);
            log.error("Razorpay webhook {} ({}) failed; Razorpay will retry: {}", eventId, type, detail);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Webhook processing failed");
        }
        record(eventId, processed.status(), processed.outcome(), processed.detail());
        log.info("Razorpay webhook {} ({}): {} {}", eventId, type, processed.status(), processed.outcome());
        return new Result(eventId, processed.status(), processed.outcome());
    }

    // --- reconciliation -----------------------------------------------------------------

    private Processed process(String type, String paymentId) {
        if (!PAYMENT_EVENTS.contains(type)) {
            return Processed.ignored("unsupported_event", type);
        }
        if (paymentId == null || !RazorpayClient.PAYMENT_ID.matcher(paymentId).matches()) {
            return Processed.ignored("no_payment", "event carries no payment id");
        }
        RazorpayPayment remote = razorpay.fetchPayment(paymentId);
        if (remote.orderId() == null) {
            return Processed.ignored("no_order", "payment " + paymentId + " has no order");
        }
        Payment order = payments.findByOrderId(remote.orderId()).orElse(null);
        if (order == null) {
            return Processed.ignored("unknown_order", "order " + remote.orderId() + " is not ours");
        }
        if (order.getProvider() != PaymentProvider.RAZORPAY) {
            return Processed.ignored("not_razorpay_order", order.getProvider().value());
        }
        if (remote.amount() != order.getAmountInSubunits() || !order.getCurrency().equals(remote.currency())) {
            log.warn("Webhook payment {} does not match order {} (amount or currency)", paymentId, order.getOrderId());
            return Processed.ignored("mismatch", "amount " + remote.amount() + " " + remote.currency()
                    + " vs order " + order.getAmountInSubunits() + " " + order.getCurrency());
        }

        String state = remote.status() == null ? "" : remote.status();
        if ("authorized".equals(state)) {
            if (order.getStatus() != PaymentStatus.CREATED) {
                return Processed.ignored("order_not_open", "order is " + order.getStatus().value());
            }
            remote = razorpay.capture(paymentId, order.getAmountInSubunits(), order.getCurrency());
            state = remote.status() == null ? "" : remote.status();
        }
        return switch (state) {
            case "captured" -> settled(order.getOrderId(), paymentId, remote.amountRefunded());
            case "refunded" -> refunded(order.getOrderId(), paymentId);
            case "failed" -> Processed.done("payment_failed", "order stays open for another attempt");
            default -> Processed.ignored("not_completed", "payment is " + state);
        };
    }

    private Processed settled(String orderId, String paymentId, long amountRefunded) {
        PaymentSettlement.Outcome outcome = settlement.settle(orderId, paymentId);
        String partial = amountRefunded > 0 ? "; partially refunded: " + amountRefunded : "";
        return switch (outcome.result()) {
            case SETTLED -> Processed.done("settled", "dues reduced" + partial);
            case ALREADY_SETTLED -> Processed.done("already_settled", "no change" + partial);
            case PAID_BY_OTHER_PAYMENT -> Processed.done("duplicate_payment",
                    "order already paid by " + outcome.payment().getPaymentId() + "; refund " + paymentId
                            + " manually");
            case CLOSED -> Processed.ignored("order_closed", "order is " + outcome.payment().getStatus().value());
            case UNKNOWN_ORDER -> Processed.ignored("unknown_order", orderId);
        };
    }

    /** A full refund marks the order refunded. Dues are not re-added automatically (see report). */
    private Processed refunded(String orderId, String paymentId) {
        String outcome = tx.execute(status -> {
            Payment locked = payments.findByOrderIdForUpdate(orderId).orElseThrow();
            if (locked.getStatus() == PaymentStatus.REFUNDED) {
                return "already_refunded";
            }
            if (locked.getStatus() != PaymentStatus.PAID) {
                // Refunded before we ever settled it: never settle it now.
                return "refunded_unsettled";
            }
            if (!paymentId.equals(locked.getPaymentId())) {
                return "refund_of_other_payment";
            }
            locked.markRefunded(clock.instant());
            payments.flush();
            log.warn("Payment {} for order {} of student {} was refunded; review the student's dues", paymentId,
                    orderId, locked.getStudentId());
            return "refunded";
        });
        return Processed.done(outcome, "payment " + paymentId);
    }

    // --- event log ----------------------------------------------------------------------

    /**
     * Records the event as being processed. Returns false when it was already processed, or
     * is being processed right now by another delivery.
     */
    private boolean claim(String eventId, String type, String orderId, String paymentId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        List<String> claimed = jdbc.queryForList("""
                insert into payment_webhook_events
                    (id, event_id, event_type, razorpay_order_id, razorpay_payment_id, status, received_at, claimed_at)
                values (?, ?, ?, ?, ?, 'processing', ?, ?)
                on conflict (event_id) do update
                   set status = 'processing',
                       attempts = payment_webhook_events.attempts + 1,
                       claimed_at = excluded.claimed_at
                 where payment_webhook_events.status = 'failed'
                    or (payment_webhook_events.status = 'processing' and payment_webhook_events.claimed_at < ?)
                returning id::text""", String.class,
                ObjectIdGenerator.generate(), eventId, truncate(type, 64), truncate(orderId, 64),
                truncate(paymentId, 64), Timestamp.from(now), Timestamp.from(now),
                Timestamp.from(now.minus(STALE_CLAIM)));
        return !claimed.isEmpty();
    }

    private void record(String eventId, String status, String outcome, String detail) {
        jdbc.update("update payment_webhook_events set status = ?, outcome = ?, detail = ?, processed_at = ? "
                        + "where event_id = ?", status, outcome, truncate(detail, 1000),
                Timestamp.from(clock.instant()), eventId);
    }

    private static String firstText(JsonNode... nodes) {
        for (JsonNode node : nodes) {
            if (node != null && node.isTextual() && !node.asText().isBlank()) {
                return node.asText();
            }
        }
        return null;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
