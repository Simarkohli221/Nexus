package com.nexus.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nexus.dues.DuesResponse;
import java.math.BigDecimal;
import java.time.Instant;

/** Request and response bodies of {@code /api/payment}. */
public final class PaymentDtos {

    private PaymentDtos() {
    }

    /**
     * Body of create-order. Both fields are accepted for compatibility and ignored: the amount
     * is computed from the caller's dues and the student is the caller.
     */
    public record CreateOrderRequest(Object amount, String studentId) {
    }

    /** Checkout result. {@code mock} with {@code razorpay_order_id} verifies a simulated order. */
    public record VerifyRequest(
            @JsonProperty("razorpay_order_id") String orderId,
            @JsonProperty("razorpay_payment_id") String paymentId,
            @JsonProperty("razorpay_signature") String signature,
            Boolean mock,
            String studentId) {

        public boolean isMock() {
            return Boolean.TRUE.equals(mock);
        }
    }

    /** The order as the checkout needs it: amount in paise. */
    public record OrderView(String id, long amount, String currency, String receipt, String status) {
        static OrderView of(Payment payment) {
            return new OrderView(payment.getOrderId(), payment.getAmountInSubunits(), payment.getCurrency(),
                    payment.getReceipt(), payment.getStatus().value());
        }
    }

    /**
     * {@code {"message": "Order created", "order": {...}, "key": ..., "mock": ...}}. The client
     * reads {@code order.id}, {@code order.amount}, {@code order.currency} and {@code key}.
     */
    public record CreateOrderResponse(String message, OrderView order, String key, boolean mock) {
    }

    public record PaymentView(
            @JsonProperty("_id") String id,
            String orderId,
            String paymentId,
            BigDecimal amount,
            BigDecimal libraryAmount,
            BigDecimal labAmount,
            BigDecimal feesAmount,
            String currency,
            PaymentStatus status,
            PaymentProvider provider,
            Instant paidAt) {
        static PaymentView of(Payment p) {
            return new PaymentView(p.getId(), p.getOrderId(), p.getPaymentId(), p.getAmount(), p.getLibraryAmount(),
                    p.getLabAmount(), p.getFeesAmount(), p.getCurrency(), p.getStatus(), p.getProvider(),
                    p.getPaidAt());
        }
    }

    public record VerifyResponse(String message, DuesResponse dues, PaymentView payment) {
    }
}
