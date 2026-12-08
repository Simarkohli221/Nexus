package com.nexus.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Mock payments must be impossible outside the dev profile. */
class PaymentModeTest {

    private static PaymentProperties properties(boolean mock, String keyId, String secret) {
        return new PaymentProperties("INR", mock, new PaymentProperties.Razorpay(keyId, secret, null,
                "https://api.razorpay.com/v1", Duration.ofSeconds(5), Duration.ofSeconds(20)));
    }

    private static MockEnvironment env(String... active) {
        MockEnvironment environment = new MockEnvironment();
        environment.setDefaultProfiles("dev");
        environment.setActiveProfiles(active);
        return environment;
    }

    @Test
    void mockIsAllowedWithTheDevProfileAlone() {
        assertThat(PaymentConfig.decide(properties(true, null, null), env("dev")).mock()).isTrue();
        // No active profile: Spring falls back to the default profile, dev.
        assertThat(PaymentConfig.decide(properties(true, null, null), env()).mock()).isTrue();
    }

    @Test
    void mockRefusesToStartWithAnyOtherProfile() {
        for (String[] profiles : new String[][] {{"prod"}, {"dev", "prod"}, {"staging"}, {"dev", "test"}}) {
            assertThatThrownBy(() -> PaymentConfig.decide(properties(true, "k", "s"), env(profiles)))
                    .as(String.join(",", profiles))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("mock-enabled");
        }
    }

    @Test
    void withoutMockTheKeysDecide() {
        PaymentMode configured = PaymentConfig.decide(properties(false, "rzp_test_x", "secret"), env("prod"));
        assertThat(configured.mock()).isFalse();
        assertThat(configured.razorpayConfigured()).isTrue();
        assertThat(PaymentConfig.decide(properties(false, "", "secret"), env("prod")).razorpayConfigured()).isFalse();
    }

    @Test
    void secretIsNeverPrinted() {
        assertThat(properties(false, "rzp_test_x", "super-secret").razorpay().toString())
                .doesNotContain("super-secret").contains("<set>");
    }
}
