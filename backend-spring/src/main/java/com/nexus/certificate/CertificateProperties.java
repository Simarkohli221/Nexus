package com.nexus.certificate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Certificate settings ({@code nexus.certificate.*}).
 *
 * @param institutionName     printed as the issuer
 * @param institutionAddress  optional line under the name
 * @param verificationBaseUrl the QR code links to {@code <this>/<application id>}
 */
@Validated
@ConfigurationProperties(prefix = "nexus.certificate")
public record CertificateProperties(
        @NotBlank String institutionName,
        String institutionAddress,
        @NotBlank @Pattern(regexp = "https?://\\S+", message = "must be an http(s) URL") String verificationBaseUrl) {

    public String verificationUrl(String applicationId) {
        String base = verificationBaseUrl.endsWith("/")
                ? verificationBaseUrl.substring(0, verificationBaseUrl.length() - 1) : verificationBaseUrl;
        return base + "/" + applicationId;
    }
}
