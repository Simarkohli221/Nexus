package com.nexus.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * {@code aiAnalysis}: {@code {summary, document_type, issues}}, keeping the snake_case
 * {@code document_type} of the Node backend.
 */
public record AiAnalysisResponse(
        String summary,
        @JsonProperty("document_type") String documentType,
        List<String> issues) {
}
