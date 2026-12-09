package com.nexus.application;

import com.nexus.application.entity.ApplicationTimelineEntry;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Read access to timelines; entries are appended through {@link com.nexus.application.entity.Application}. */
public interface ApplicationTimelineRepository extends JpaRepository<ApplicationTimelineEntry, String> {

    List<ApplicationTimelineEntry> findByApplication_IdOrderByOccurredAtAscIdAsc(String applicationId);
}
