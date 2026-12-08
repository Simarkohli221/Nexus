package com.nexus.application.dto;

import com.nexus.application.entity.DocumentType;
import java.time.Instant;

/**
 * One entry of {@code documents[]}: {@code {type, name, url, uploadedAt}}.
 */
public record DocumentResponse(DocumentType type, String name, String url, Instant uploadedAt) {
}
