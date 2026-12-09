package com.nexus.payment;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Arrays;

/** Who processed a payment, as allowed by ck_payments_provider. */
public enum PaymentProvider {
    RAZORPAY("razorpay"),
    /** Simulated payment: development profile only, no money moves. */
    MOCK("mock");

    private final String value;

    PaymentProvider(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    @Converter(autoApply = true)
    public static class DbConverter implements AttributeConverter<PaymentProvider, String> {
        @Override
        public String convertToDatabaseColumn(PaymentProvider provider) {
            return provider == null ? null : provider.value;
        }

        @Override
        public PaymentProvider convertToEntityAttribute(String value) {
            return value == null ? null : Arrays.stream(values()).filter(p -> p.value.equals(value)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Unknown payment provider in database: " + value));
        }
    }
}
