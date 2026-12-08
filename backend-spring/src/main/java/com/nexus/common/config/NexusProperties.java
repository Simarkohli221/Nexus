package com.nexus.common.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Application-specific settings bound from the {@code nexus.*} namespace.
 *
 * @param cors            CORS settings for the React frontend
 * @param frontendBaseUrl public URL of the React app (used later for QR verification links)
 */
@Validated
@ConfigurationProperties(prefix = "nexus")
public record NexusProperties(
        @Valid Cors cors,
        @NotBlank String frontendBaseUrl) {

    /**
     * @param allowedOrigins exact origins allowed to call the API, e.g. http://localhost:5173
     */
    public record Cors(@NotEmpty List<@NotBlank String> allowedOrigins) {
    }
}
