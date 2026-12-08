package com.nexus.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.application.entity.Application;
import com.nexus.application.entity.DocumentAnalysis;
import com.nexus.application.entity.DocumentType;
import com.nexus.user.Role;
import com.nexus.user.User;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The application-level aiAnalysis built from each document's own analysis.
 */
class AiAnalysisAggregationTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    private final Application application = new Application(new User("Asha", "a@x.edu", "hash", Role.STUDENT));

    private void store(DocumentType type, DocumentAnalysis analysis) {
        application.storeDocument(type, type.value() + ".pdf", "a".repeat(64), "application/pdf", 10, NOW, analysis);
    }

    @Test
    void aggregatesInRequiredOrderWithTypePrefixes() {
        store(DocumentType.LAB, DocumentAnalysis.completed("Lab Clearance", "Lab cleared", List.of("Stamp faint"), NOW));
        store(DocumentType.ID, DocumentAnalysis.completed("ID Card", "ID of Asha", List.of(), NOW));
        store(DocumentType.LIBRARY, DocumentAnalysis.completed("Library Receipt", "Books returned",
                List.of("Library dues outstanding", "Date unclear"), NOW));

        assertThat(application.getAiSummary())
                .isEqualTo("id: ID of Asha | library: Books returned | lab: Lab cleared");
        assertThat(application.getAiDocumentType())
                .isEqualTo("id: ID Card, library: Library Receipt, lab: Lab Clearance");
        assertThat(application.getAiIssueTexts()).containsExactly(
                "library: Library dues outstanding", "library: Date unclear", "lab: Stamp faint");
        assertThat(CriticalIssueDetector.criticalIssues(application.getAiIssueTexts()))
                .containsExactly("library: Library dues outstanding");
        assertThat(application.getUnsettledAnalysisTypes()).isEmpty();
    }

    @Test
    void failuresAddNoIssuesButBlockAndReplacementResets() {
        store(DocumentType.ID, DocumentAnalysis.completed("ID Card", "ID", List.of("Fake seal"), NOW));
        store(DocumentType.LAB, DocumentAnalysis.failed("AI provider timed out", NOW));
        store(DocumentType.LIBRARY, DocumentAnalysis.unreadable(NOW));

        assertThat(application.getAiIssueTexts()).containsExactly("id: Fake seal",
                "library: Low OCR quality: no readable text found");
        assertThat(application.getAiSummary()).contains("lab: AI analysis unavailable (AI provider timed out)");
        assertThat(application.getUnsettledAnalysisTypes()).containsExactly(DocumentType.LAB);

        // Replacing the ID drops its old issues entirely.
        store(DocumentType.ID, DocumentAnalysis.completed("ID Card", "New ID", List.of(), NOW));
        assertThat(application.getAiIssueTexts()).containsExactly("library: Low OCR quality: no readable text found");
        assertThat(application.getDocuments()).hasSize(3);

        application.recordDocumentAnalysis(DocumentType.LAB, DocumentAnalysis.completed("Lab Clearance", "ok",
                List.of(), NOW));
        assertThat(application.getUnsettledAnalysisTypes()).isEmpty();
    }
}
