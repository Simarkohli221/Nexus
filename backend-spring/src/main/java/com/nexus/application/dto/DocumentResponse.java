package com.nexus.application.dto;

import com.nexus.application.entity.DocumentType;
import java.time.Instant;

/**
 * One entry of {@code documents[]}. {@code type}, {@code name} and {@code url} are the
 * Node fields; {@code url} is now the authenticated download path relative to the API
 * root ({@code /applications/{id}/documents/{type}}), never a file-system or public path.
 */
public record DocumentResponse(
        DocumentType type,
        String name,
        String url,
        String contentType,
        Long size,
        Instant uploadedAt,
        DocumentAnalysisResponse analysis) {
}
