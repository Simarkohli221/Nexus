package com.nexus.ai;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * OpenRouter settings ({@code nexus.ai.openrouter.*}).
 *
 * @param apiKey         NEXUS_OPENROUTER_API_KEY; when empty, analyses fail (and block approval)
 *                       instead of the application failing to start
 * @param baseUrl        OpenAI-compatible API root
 * @param model          model id (Node used "openrouter/free")
 * @param connectTimeout TCP connect timeout
 * @param readTimeout    time allowed for the model's answer
 * @param maxInputChars  OCR text sent to the model is cut to this length
 */
@Validated
@ConfigurationProperties(prefix = "nexus.ai.openrouter")
public record OpenRouterProperties(
        String apiKey,
        @NotBlank String baseUrl,
        @NotBlank String model,
        @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout,
        @Min(100) int maxInputChars) {

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String toString() {
        // Never print the key.
        return "OpenRouterProperties[baseUrl=" + baseUrl + ", model=" + model + ", apiKey="
                + (hasApiKey() ? "<set>" : "<missing>") + "]";
    }
}
