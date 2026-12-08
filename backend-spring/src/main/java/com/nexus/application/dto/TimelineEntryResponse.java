package com.nexus.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * One entry of {@code timeline[]}: {@code {_id, role, action, comment, date}}.
 */
public record TimelineEntryResponse(
        @JsonProperty("_id") String id,
        String role,
        String action,
        String comment,
        Instant date) {
}
