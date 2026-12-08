package com.nexus.application.mapper;

import com.nexus.application.dto.AiAnalysisResponse;
import com.nexus.application.dto.ApplicationResponse;
import com.nexus.application.dto.DocumentResponse;
import com.nexus.application.dto.StudentSummary;
import com.nexus.application.dto.TimelineEntryResponse;
import com.nexus.application.entity.Application;

/**
 * Entity to response mapping. Call inside a transaction: it reads lazy associations.
 */
public final class ApplicationMapper {

    private ApplicationMapper() {
    }

    public static ApplicationResponse toResponse(Application application) {
        return new ApplicationResponse(
                application.getId(),
                StudentSummary.from(application.getStudent()),
                application.getStatus(),
                application.getCurrentStage(),
                application.getDocuments().stream()
                        .map(d -> new DocumentResponse(d.getType(), d.getName(), d.getUrl(), d.getUploadedAt()))
                        .toList(),
                new AiAnalysisResponse(application.getAiSummary(), application.getAiDocumentType(),
                        application.getAiIssueTexts()),
                application.getTimeline().stream()
                        .map(t -> new TimelineEntryResponse(t.getId(), t.getRole(), t.getAction(), t.getComment(),
                                t.getOccurredAt()))
                        .toList(),
                application.getCreatedAt(),
                application.getUpdatedAt());
    }
}
