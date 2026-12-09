package com.nexus.application.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One AI-reported issue (MongoDB applications.aiAnalysis.issues[]), kept in order.
 */
@Entity
@Table(name = "application_ai_issues")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplicationAiIssue {

    @EmbeddedId
    private ApplicationAiIssueId id;

    @MapsId("applicationId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false)
    private Application application;

    @Setter(AccessLevel.PACKAGE)
    @Column(name = "issue", nullable = false, columnDefinition = "text")
    private String issue;

    ApplicationAiIssue(Application application, int position, String issue) {
        this.id = new ApplicationAiIssueId(application.getId(), position);
        this.application = application;
        this.issue = issue;
    }

    public int getPosition() {
        return id.getPosition();
    }
}
