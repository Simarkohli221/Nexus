package com.nexus.application;

import com.nexus.application.entity.ApplicationAiIssue;
import com.nexus.application.entity.ApplicationAiIssueId;
import org.springframework.data.jpa.repository.JpaRepository;

/** Read access to AI issues; they are written through {@link com.nexus.application.entity.Application}. */
public interface ApplicationAiIssueRepository extends JpaRepository<ApplicationAiIssue, ApplicationAiIssueId> {
}
