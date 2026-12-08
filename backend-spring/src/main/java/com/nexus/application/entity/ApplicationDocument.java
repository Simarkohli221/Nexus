package com.nexus.application.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * An uploaded clearance document (MongoDB applications.documents[]); one per type, with
 * its own OCR + AI analysis.
 */
@Entity
@Table(name = "application_documents")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplicationDocument {

    @EmbeddedId
    private ApplicationDocumentId id;

    @MapsId("applicationId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false)
    private Application application;

    /** Original file name, shown to users. */
    @Column(name = "name", nullable = false)
    private String name;

    /** Legacy Node path of a migrated document; null for privately stored files. */
    @Column(name = "url", length = 1024)
    private String legacyUrl;

    /** Opaque key in private storage. Never sent to clients. */
    @Column(name = "storage_key", length = 64)
    private String storageKey;

    @Column(name = "content_type", length = 100)
    private String contentType;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    @Column(name = "analysis_status", nullable = false, length = 20)
    private AnalysisStatus analysisStatus = AnalysisStatus.PENDING;

    @Column(name = "ai_document_type", length = 100)
    private String aiDocumentType;

    @Column(name = "ai_summary", columnDefinition = "text")
    private String aiSummary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "ai_issues", nullable = false, columnDefinition = "jsonb")
    private List<String> aiIssues = new ArrayList<>();

    @Column(name = "analysis_error")
    private String analysisError;

    @Column(name = "analyzed_at")
    private Instant analyzedAt;

    ApplicationDocument(Application application, DocumentType type) {
        this.id = new ApplicationDocumentId(application.getId(), type);
        this.application = application;
    }

    /** Points this document at a newly stored file and resets its analysis. */
    void replaceFile(String name, String storageKey, String contentType, long sizeBytes, Instant uploadedAt) {
        this.name = name;
        this.storageKey = storageKey;
        this.legacyUrl = null;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.uploadedAt = uploadedAt;
        recordAnalysis(DocumentAnalysis.notAnalysed());
    }

    void recordAnalysis(DocumentAnalysis analysis) {
        this.analysisStatus = analysis.status();
        this.aiDocumentType = analysis.documentType();
        this.aiSummary = analysis.summary();
        this.aiIssues = new ArrayList<>(analysis.issues());
        this.analysisError = analysis.error();
        this.analyzedAt = analysis.analyzedAt();
    }

    public DocumentType getType() {
        return DocumentType.fromValue(id.getType())
                .orElseThrow(() -> new IllegalStateException("Unknown document type in database: " + id.getType()));
    }

    public List<String> getAiIssues() {
        return List.copyOf(aiIssues);
    }

    public boolean hasStoredFile() {
        return storageKey != null;
    }
}
