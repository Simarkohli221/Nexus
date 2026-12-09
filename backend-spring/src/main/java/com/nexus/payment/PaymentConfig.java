package com.nexus.payment;

import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Slf4j
@Configuration
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentConfig {

    static final String DEV_PROFILE = "dev";

    /**
     * Mock payments clear dues without money moving, so they are refused anywhere but the dev
     * profile: the application does not start if they are enabled with another profile.
     */
    @Bean
    PaymentMode paymentMode(PaymentProperties properties, Environment environment) {
        return decide(properties, environment);
    }

    static PaymentMode decide(PaymentProperties properties, Environment environment) {
        String[] active = environment.getActiveProfiles();
        if (active.length == 0) {
            active = environment.getDefaultProfiles();
        }
        boolean devOnly = Set.of(active).equals(Set.of(DEV_PROFILE));
        if (properties.mockEnabled() && !devOnly) {
            throw new IllegalStateException(
                    "nexus.payments.mock-enabled is only allowed when 'dev' is the only active profile");
        }
        boolean configured = properties.razorpay().isConfigured();
        if (properties.mockEnabled()) {
            log.warn("MOCK PAYMENTS ENABLED (dev profile): orders are simulated and no money moves");
        } else if (!configured) {
            log.warn("Razorpay keys are not configured: payment orders will be refused");
        }
        return new PaymentMode(properties.mockEnabled(), configured);
    }
}
