package com.nexus.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nexus.application.entity.AnalysisStatus;
import java.time.Instant;
import java.util.List;

/**
 * One document's own analysis: the {@code aiAnalysis} fields plus its status
 * (pending, completed, unreadable, failed) and a client-safe error.
 */
public record DocumentAnalysisResponse(
        AnalysisStatus status,
        String summary,
        @JsonProperty("document_type") String documentType,
        List<String> issues,
        String error,
        Instant analyzedAt) {
}
