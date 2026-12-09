package com.nexus.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Payment settings ({@code nexus.payments.*}).
 *
 * @param currency    order currency; amounts are converted to paise, so only INR is supported
 * @param mockEnabled simulated payments for local development. Honoured only with the dev
 *                    profile: startup fails if it is set with any other profile
 * @param razorpay    Razorpay API credentials and endpoint
 */
@Validated
@ConfigurationProperties(prefix = "nexus.payments")
public record PaymentProperties(
        @NotBlank @Pattern(regexp = "INR", message = "only INR is supported") String currency,
        boolean mockEnabled,
        @Valid @NotNull Razorpay razorpay) {

    /**
     * @param keyId      NEXUS_RAZORPAY_KEY_ID (public; sent to the checkout)
     * @param keySecret  NEXUS_RAZORPAY_KEY_SECRET (never logged or returned)
     * @param webhookSecret NEXUS_RAZORPAY_WEBHOOK_SECRET, set in the Razorpay dashboard for the
     *                      webhook; without it webhooks are refused (503)
     * @param baseUrl    API root
     */
    public record Razorpay(
            String keyId,
            String keySecret,
            String webhookSecret,
            @NotBlank String baseUrl,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout) {

        public boolean isConfigured() {
            return keyId != null && !keyId.isBlank() && keySecret != null && !keySecret.isBlank();
        }

        public boolean hasWebhookSecret() {
            return webhookSecret != null && !webhookSecret.isBlank();
        }

        @Override
        public String toString() {
            return "Razorpay[baseUrl=" + baseUrl + ", keyId=" + (keyId == null || keyId.isBlank() ? "<missing>" : keyId)
                    + ", keySecret=" + (keySecret == null || keySecret.isBlank() ? "<missing>" : "<set>")
                    + ", webhookSecret=" + (hasWebhookSecret() ? "<set>" : "<missing>") + "]";
        }
    }
}
