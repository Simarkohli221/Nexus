package com.nexus.application.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Primary key of application_ai_issues: (application_id, position).
 */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplicationAiIssueId implements Serializable {

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "application_id", length = 24, nullable = false)
    private String applicationId;

    @Column(name = "position", nullable = false)
    private int position;

    ApplicationAiIssueId(String applicationId, int position) {
        this.applicationId = applicationId;
        this.position = position;
    }
}
