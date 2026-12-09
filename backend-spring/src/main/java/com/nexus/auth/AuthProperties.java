package com.nexus.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Authentication settings ({@code nexus.auth.*}).
 *
 * @param jwtSecret      HS256 signing key (NEXUS_JWT_SECRET), at least 32 bytes
 * @param tokenTtl       token lifetime (1 day, as in the Node backend)
 * @param loginRateLimit failed-login throttling
 */
@Validated
@ConfigurationProperties(prefix = "nexus.auth")
public record AuthProperties(
        @NotBlank(message = "must be set (environment variable NEXUS_JWT_SECRET)") String jwtSecret,
        @NotNull Duration tokenTtl,
        @Valid @NotNull LoginRateLimit loginRateLimit) {

    public record LoginRateLimit(
            @Min(1) int maxFailuresPerAccount,
            @Min(1) int maxFailuresPerClient,
            @NotNull Duration window) {
    }
}
