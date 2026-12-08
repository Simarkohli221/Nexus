package com.nexus.payment;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Arrays;

/** Payment status, as allowed by ck_payments_status. */
public enum PaymentStatus {
    CREATED("created"),
    PAID("paid"),
    FAILED("failed"),
    /** Paid, then refunded in full at Razorpay (reported by webhook). Dues are not re-added. */
    REFUNDED("refunded");

    private final String value;

    PaymentStatus(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    @Converter(autoApply = true)
    public static class DbConverter implements AttributeConverter<PaymentStatus, String> {
        @Override
        public String convertToDatabaseColumn(PaymentStatus status) {
            return status == null ? null : status.value;
        }

        @Override
        public PaymentStatus convertToEntityAttribute(String value) {
            return value == null ? null : Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Unknown payment status in database: " + value));
        }
    }
}
