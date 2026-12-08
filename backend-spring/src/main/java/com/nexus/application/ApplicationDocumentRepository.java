package com.nexus.application;

import com.nexus.application.entity.ApplicationDocument;
import com.nexus.application.entity.ApplicationDocumentId;
import org.springframework.data.jpa.repository.JpaRepository;

/** Read access to documents; they are written through {@link com.nexus.application.entity.Application}. */
public interface ApplicationDocumentRepository extends JpaRepository<ApplicationDocument, ApplicationDocumentId> {
}
