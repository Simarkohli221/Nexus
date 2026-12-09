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
 * Primary key of application_documents: (application_id, type). The type is kept as its
 * column value because JPA attribute converters do not apply to identifier attributes.
 */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplicationDocumentId implements Serializable {

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "application_id", length = 24, nullable = false)
    private String applicationId;

    @Column(name = "type", length = 20, nullable = false)
    private String type;

    ApplicationDocumentId(String applicationId, DocumentType type) {
        this.applicationId = applicationId;
        this.type = type.value();
    }
}
