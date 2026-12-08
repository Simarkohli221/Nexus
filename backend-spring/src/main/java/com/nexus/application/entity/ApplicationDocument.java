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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * An uploaded clearance document (MongoDB applications.documents[]); one per type.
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

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "url", nullable = false, length = 1024)
    private String url;

    @Column(name = "content_type", length = 100)
    private String contentType;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    ApplicationDocument(Application application, DocumentType type, String name, String url, String contentType,
                        Long sizeBytes, Instant uploadedAt) {
        this.id = new ApplicationDocumentId(application.getId(), type);
        this.application = application;
        replace(name, url, contentType, sizeBytes, uploadedAt);
    }

    void replace(String name, String url, String contentType, Long sizeBytes, Instant uploadedAt) {
        this.name = name;
        this.url = url;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.uploadedAt = uploadedAt;
    }

    public DocumentType getType() {
        return DocumentType.fromValue(id.getType())
                .orElseThrow(() -> new IllegalStateException("Unknown document type in database: " + id.getType()));
    }
}
