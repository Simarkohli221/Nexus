package com.nexus.application.mapper;

import com.nexus.application.dto.AiAnalysisResponse;
import com.nexus.application.dto.DocumentAnalysisResponse;
import com.nexus.application.dto.ApplicationResponse;
import com.nexus.application.dto.DocumentResponse;
import com.nexus.application.dto.StudentSummary;
import com.nexus.application.dto.TimelineEntryResponse;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.ApplicationDocument;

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
                        .map(d -> toResponse(application.getId(), d))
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

    /** Download path of a document, relative to the API root. */
    public static String downloadPath(String applicationId, ApplicationDocument document) {
        return "/applications/" + applicationId + "/documents/" + document.getType().value();
    }

    private static DocumentResponse toResponse(String applicationId, ApplicationDocument d) {
        return new DocumentResponse(d.getType(), d.getName(), downloadPath(applicationId, d), d.getContentType(),
                d.getSizeBytes(), d.getUploadedAt(),
                new DocumentAnalysisResponse(d.getAnalysisStatus(), d.getAiSummary(), d.getAiDocumentType(),
                        d.getAiIssues(), d.getAnalysisError(), d.getAnalyzedAt()));
    }
}
