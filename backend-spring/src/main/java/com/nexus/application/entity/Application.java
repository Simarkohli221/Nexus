package com.nexus.application.entity;

import com.nexus.common.id.GeneratedObjectId;
import com.nexus.user.User;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * A clearance application (table applications; MongoDB collection applications).
 *
 * <p>The MongoDB sub-documents live in child tables owned by this aggregate:
 * documents[] in application_documents, timeline[] in application_timeline and
 * aiAnalysis.issues[] in application_ai_issues. Change them only through this class.
 *
 * <p>The collections use SUBSELECT fetching: listing N applications loads each child table
 * with one {@code application_id IN (select ...)} query. Hibernate's batch fetching is not
 * used because it binds the ids as a SQL array, which does not match the CHAR(24) columns
 * on PostgreSQL and silently returns no rows.
 */
@Entity
@Table(name = "applications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Application {

    @Id
    @GeneratedObjectId
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 24, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "student_id", nullable = false, updatable = false)
    private User student;

    @Setter
    @Column(name = "status", nullable = false, length = 20)
    private ApplicationStatus status;

    @Setter
    @Column(name = "current_stage", nullable = false, length = 20)
    private ApplicationStage currentStage;

    @Column(name = "ai_document_type", length = 100)
    private String aiDocumentType;

    @Column(name = "ai_summary", columnDefinition = "text")
    private String aiSummary;

    @Setter
    @Column(name = "last_reminder_at")
    private Instant lastReminderAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Getter(AccessLevel.NONE)
    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("uploadedAt ASC")
    @Fetch(FetchMode.SUBSELECT)
    private List<ApplicationDocument> documents = new ArrayList<>();

    @Getter(AccessLevel.NONE)
    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("occurredAt ASC, id ASC")
    @Fetch(FetchMode.SUBSELECT)
    private List<ApplicationTimelineEntry> timeline = new ArrayList<>();

    @Getter(AccessLevel.NONE)
    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id.position ASC")
    @Fetch(FetchMode.SUBSELECT)
    private List<ApplicationAiIssue> aiIssues = new ArrayList<>();

    /** A new application: pending at the lab stage, as in the Node backend. */
    public Application(User student) {
        this.student = student;
        this.status = ApplicationStatus.PENDING;
        this.currentStage = ApplicationStage.LAB;
    }

    public List<ApplicationDocument> getDocuments() {
        return Collections.unmodifiableList(documents);
    }

    public List<ApplicationTimelineEntry> getTimeline() {
        return Collections.unmodifiableList(timeline);
    }

    public List<ApplicationAiIssue> getAiIssues() {
        return Collections.unmodifiableList(aiIssues);
    }

    /** aiAnalysis.issues as plain strings, in their original order. */
    public List<String> getAiIssueTexts() {
        return aiIssues.stream().map(ApplicationAiIssue::getIssue).toList();
    }

    public Set<DocumentType> getUploadedDocumentTypes() {
        Set<DocumentType> types = EnumSet.noneOf(DocumentType.class);
        documents.forEach(d -> types.add(d.getType()));
        return types;
    }

    public Optional<ApplicationDocument> findDocument(DocumentType type) {
        return documents.stream().filter(d -> d.getType() == type).findFirst();
    }

    /** Stores a document, replacing an earlier one of the same type (one per type). */
    public ApplicationDocument putDocument(DocumentType type, String name, String url, String contentType,
                                           Long sizeBytes, Instant uploadedAt) {
        Optional<ApplicationDocument> existing = findDocument(type);
        if (existing.isPresent()) {
            existing.get().replace(name, url, contentType, sizeBytes, uploadedAt);
            return existing.get();
        }
        ApplicationDocument document = new ApplicationDocument(this, type, name, url, contentType, sizeBytes,
                uploadedAt);
        documents.add(document);
        return document;
    }

    /** Appends a timeline entry. Entries are never edited or removed. */
    public ApplicationTimelineEntry addTimelineEntry(String role, String action, String comment, Instant occurredAt) {
        ApplicationTimelineEntry entry = new ApplicationTimelineEntry(this, role, action, comment, occurredAt);
        timeline.add(entry);
        return entry;
    }

    /**
     * Replaces aiAnalysis. Issues are updated in place by position, so the primary key
     * (application_id, position) is never deleted and re-inserted in one flush.
     */
    public void setAiAnalysis(String summary, String documentType, List<String> issues) {
        this.aiSummary = summary;
        this.aiDocumentType = documentType;
        List<String> next = issues == null ? List.of() : issues;
        for (int i = 0; i < next.size(); i++) {
            if (i < aiIssues.size()) {
                aiIssues.get(i).setIssue(next.get(i));
            } else {
                aiIssues.add(new ApplicationAiIssue(this, i, next.get(i)));
            }
        }
        while (aiIssues.size() > next.size()) {
            aiIssues.remove(aiIssues.size() - 1);
        }
    }

    /** A student id that does not initialize the lazy student proxy. */
    public String getStudentId() {
        return student.getId();
    }
}
