package com.nexus.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.support.RazorpayStub;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Checkout signature validation (HMAC-SHA256 of order_id|payment_id with the key secret). */
class RazorpaySignatureTest {

    private static final RazorpayClient CLIENT = new RazorpayClient(new PaymentProperties("INR", false,
            new PaymentProperties.Razorpay(RazorpayStub.KEY_ID, RazorpayStub.KEY_SECRET, RazorpayStub.WEBHOOK_SECRET, "http://127.0.0.1:9/unused",
                    Duration.ofSeconds(1), Duration.ofSeconds(1))));

    @Test
    void acceptsTheSignatureRazorpayComputes() {
        String signature = RazorpayStub.signature("order_Abc123", "pay_Def456");
        assertThat(CLIENT.isValidSignature("order_Abc123", "pay_Def456", signature)).isTrue();
        assertThat(CLIENT.isValidSignature("order_Abc123", "pay_Def456", signature.toUpperCase())).isTrue();
    }

    @Test
    void rejectsAnythingElse() {
        String signature = RazorpayStub.signature("order_Abc123", "pay_Def456");
        assertThat(CLIENT.isValidSignature("order_Abc124", "pay_Def456", signature)).isFalse();
        assertThat(CLIENT.isValidSignature("order_Abc123", "pay_Def457", signature)).isFalse();
        assertThat(CLIENT.isValidSignature("order_Abc123", "pay_Def456",
                RazorpayStub.signature("order_Abc123", "pay_Def456", "other-secret"))).isFalse();
        assertThat(CLIENT.isValidSignature("order_Abc123", "pay_Def456", signature.substring(1))).isFalse();
        assertThat(CLIENT.isValidSignature("order_Abc123", "pay_Def456", null)).isFalse();
        assertThat(CLIENT.isValidSignature("order_../x", "pay_Def456", signature)).isFalse();
    }

    @Test
    void withoutKeysNothingIsValid() {
        RazorpayClient unconfigured = new RazorpayClient(new PaymentProperties("INR", false,
                new PaymentProperties.Razorpay("", "", "", "http://127.0.0.1:9/unused", Duration.ofSeconds(1),
                        Duration.ofSeconds(1))));
        assertThat(unconfigured.isValidSignature("order_Abc123", "pay_Def456",
                RazorpayStub.signature("order_Abc123", "pay_Def456", "x"))).isFalse();
    }
}
