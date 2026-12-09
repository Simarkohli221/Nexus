package com.nexus.application.entity;

import com.nexus.common.id.GeneratedObjectId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One workflow event (MongoDB applications.timeline[]). Append-only: entries are never updated.
 */
@Entity
@Immutable
@Table(name = "application_timeline")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplicationTimelineEntry {

    @Id
    @GeneratedObjectId
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 24, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false, updatable = false)
    private Application application;

    /** student, lab, hod, principal or system. */
    @Column(name = "role", nullable = false, length = 20)
    private String role;

    @Column(name = "action", nullable = false, length = 50)
    private String action;

    @Column(name = "comment", columnDefinition = "text")
    private String comment;

    /** MongoDB timeline[].date. */
    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    ApplicationTimelineEntry(Application application, String role, String action, String comment,
                             Instant occurredAt) {
        this.application = application;
        this.role = role;
        this.action = action;
        this.comment = comment;
        this.occurredAt = occurredAt;
    }
}
