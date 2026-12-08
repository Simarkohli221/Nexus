package com.nexus.dues;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Validation of a single dues amount, shared by the dues API and the CSV import.
 *
 * <p>An amount is a non-negative number of rupees with at most two decimal places and at
 * most {@link #MAX}. Values are never rounded: {@code 10.005} is rejected, not changed.
 */
public final class DuesAmounts {

    /** Upper bound for one component; well inside NUMERIC(12,2) and Razorpay's order limits. */
    public static final BigDecimal MAX = new BigDecimal("10000000.00");

    private DuesAmounts() {
    }

    /** The problem with {@code value} for {@code field}, or empty when it is valid. */
    public static Optional<String> problem(String field, BigDecimal value) {
        if (value == null) {
            return Optional.of(field + " is required");
        }
        if (value.signum() < 0) {
            return Optional.of(field + " must not be negative");
        }
        if (value.stripTrailingZeros().scale() > 2) {
            return Optional.of(field + " must have at most 2 decimal places");
        }
        if (value.compareTo(MAX) > 0) {
            return Optional.of(field + " must not exceed " + MAX.toPlainString());
        }
        return Optional.empty();
    }

    /** {@code value} at scale 2, after it passed {@link #problem}. */
    public static BigDecimal normalize(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    /**
     * Parses a CSV cell: plain decimal notation only (no exponent, thousands separators or
     * currency symbols, which would be guesses).
     *
     * @throws IllegalArgumentException with a client-safe message
     */
    public static BigDecimal parse(String field, String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException(field + " is required");
        }
        if (!text.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)")) {
            throw new IllegalArgumentException(field + " is not a valid amount");
        }
        BigDecimal value = new BigDecimal(text);
        problem(field, value).ifPresent(message -> {
            throw new IllegalArgumentException(message);
        });
        return normalize(value);
    }
}
