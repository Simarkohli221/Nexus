package com.nexus.application.entity;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Result of analysing one document: the Node {@code aiAnalysis} fields plus a status.
 *
 * @param error client-safe failure reason; only for {@link AnalysisStatus#FAILED}
 */
public record DocumentAnalysis(
        AnalysisStatus status,
        String documentType,
        String summary,
        List<String> issues,
        String error,
        Instant analyzedAt) {

    public DocumentAnalysis {
        Objects.requireNonNull(status, "status");
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    public static DocumentAnalysis completed(String documentType, String summary, List<String> issues,
                                             Instant at) {
        return new DocumentAnalysis(AnalysisStatus.COMPLETED, documentType, summary, issues, null, at);
    }

    public static DocumentAnalysis unreadable(Instant at) {
        return new DocumentAnalysis(AnalysisStatus.UNREADABLE, "Unknown", "No readable text",
                List.of("Low OCR quality: no readable text found"), null, at);
    }

    public static DocumentAnalysis failed(String error, Instant at) {
        return new DocumentAnalysis(AnalysisStatus.FAILED, null, null, List.of(), error, at);
    }

    public static DocumentAnalysis notAnalysed() {
        return new DocumentAnalysis(AnalysisStatus.PENDING, null, null, List.of(), null, null);
    }
}
