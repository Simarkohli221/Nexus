package com.nexus.application;

import com.nexus.application.entity.ApplicationDocument;
import com.nexus.application.entity.ApplicationDocumentId;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Read access to documents; they are written through {@link com.nexus.application.entity.Application}. */
public interface ApplicationDocumentRepository extends JpaRepository<ApplicationDocument, ApplicationDocumentId> {

    @Query("select d.storageKey from ApplicationDocument d where d.storageKey is not null")
    Set<String> findAllStorageKeys();
}
