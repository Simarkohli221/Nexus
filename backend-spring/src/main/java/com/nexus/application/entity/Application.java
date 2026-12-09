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

    /**
     * Stores a newly uploaded file as the document of its type, replacing the earlier one
     * (one document per type), and records its analysis.
     *
     * @return the storage key of the replaced file, to delete once the change is committed
     */
    public Optional<String> storeDocument(DocumentType type, String name, String storageKey, String contentType,
                                          long sizeBytes, Instant uploadedAt, DocumentAnalysis analysis) {
        ApplicationDocument document = findDocument(type).orElse(null);
        String replacedKey = null;
        if (document == null) {
            document = new ApplicationDocument(this, type);
            documents.add(document);
        } else {
            replacedKey = document.getStorageKey();
        }
        document.replaceFile(name, storageKey, contentType, sizeBytes, uploadedAt);
        document.recordAnalysis(analysis);
        refreshAiAnalysis();
        return Optional.ofNullable(replacedKey);
    }

    /** Records a new analysis of an existing document (for example a retry after a provider error). */
    public void recordDocumentAnalysis(DocumentType type, DocumentAnalysis analysis) {
        ApplicationDocument document = findDocument(type)
                .orElseThrow(() -> new IllegalStateException("No " + type.value() + " document"));
        document.recordAnalysis(analysis);
        refreshAiAnalysis();
    }

    /** Documents whose analysis reviewers cannot rely on yet (pending or failed), in required order. */
    public List<DocumentType> getUnsettledAnalysisTypes() {
        return DocumentType.REQUIRED.stream()
                .filter(type -> findDocument(type).map(d -> !d.getAnalysisStatus().isSettled()).orElse(false))
                .toList();
    }

    /**
     * Rebuilds the application-level aiAnalysis from the documents' own analyses, in
     * id, library, lab order. Each issue is prefixed with its document type; the prefixes
     * contain none of the critical keywords, so the auto-reject rule sees exactly the AI's
     * own issue texts. Failed or pending analyses add no issues (they block approval instead).
     */
    public void refreshAiAnalysis() {
        List<String> summaries = new ArrayList<>();
        List<String> types = new ArrayList<>();
        List<String> issues = new ArrayList<>();
        for (DocumentType type : DocumentType.REQUIRED) {
            Optional<ApplicationDocument> found = findDocument(type);
            if (found.isEmpty()) {
                continue;
            }
            ApplicationDocument d = found.get();
            String prefix = type.value() + ": ";
            switch (d.getAnalysisStatus()) {
                case COMPLETED, UNREADABLE -> {
                    summaries.add(prefix + (d.getAiSummary() == null ? "" : d.getAiSummary()));
                    if (d.getAiDocumentType() != null && !d.getAiDocumentType().isBlank()) {
                        types.add(prefix + d.getAiDocumentType());
                    }
                    d.getAiIssues().forEach(issue -> issues.add(prefix + issue));
                }
                case FAILED -> summaries.add(prefix + "AI analysis unavailable (" + d.getAnalysisError() + ")");
                case PENDING -> summaries.add(prefix + "not analysed yet");
            }
        }
        setAiAnalysis(summaries.isEmpty() ? null : String.join(" | ", summaries),
                types.isEmpty() ? null : truncate(String.join(", ", types), 100),
                issues);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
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
