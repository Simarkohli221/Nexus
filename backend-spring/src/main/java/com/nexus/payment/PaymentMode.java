package com.nexus.payment;

/**
 * How new orders are processed, decided once at startup.
 *
 * @param mock               true: simulated orders (dev profile only, explicitly enabled)
 * @param razorpayConfigured Razorpay keys are present
 */
public record PaymentMode(boolean mock, boolean razorpayConfigured) {
}
