package com.nexus.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nexus.application.entity.ApplicationStage;
import com.nexus.application.entity.ApplicationStatus;
import java.time.Instant;
import java.util.List;

/**
 * An application in the shape of the Node backend's Mongoose document, with
 * {@code studentId} populated as {@code {_id, name, email}}.
 */
public record ApplicationResponse(
        @JsonProperty("_id") String id,
        StudentSummary studentId,
        ApplicationStatus status,
        ApplicationStage currentStage,
        List<DocumentResponse> documents,
        AiAnalysisResponse aiAnalysis,
        List<TimelineEntryResponse> timeline,
        Instant createdAt,
        Instant updatedAt) {
}
