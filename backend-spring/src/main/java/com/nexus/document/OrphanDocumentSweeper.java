package com.nexus.document;

import com.nexus.application.ApplicationDocumentRepository;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes stored files that no document refers to: left behind when a process died
 * mid-upload, when a delete after a replacement failed, or when an application was
 * deleted. Recent files are skipped because an upload may still be in progress.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrphanDocumentSweeper {

    private final DocumentStorage storage;
    private final ApplicationDocumentRepository documents;
    private final DocumentProperties properties;
    private final Clock clock;

    @Scheduled(cron = "${nexus.documents.orphan-sweep.cron}")
    public void scheduledSweep() {
        if (properties.orphanSweep().enabled()) {
            sweep();
        }
    }

    /** @return the number of files deleted */
    public int sweep() {
        try {
            List<String> candidates = storage.keysOlderThan(clock.instant().minus(properties.orphanSweep().minAge()));
            if (candidates.isEmpty()) {
                return 0;
            }
            Set<String> referenced = documents.findAllStorageKeys();
            int deleted = 0;
            for (String key : candidates) {
                if (!referenced.contains(key)) {
                    storage.deleteQuietly(key);
                    deleted++;
                }
            }
            if (deleted > 0) {
                log.info("Deleted {} orphaned document file(s)", deleted);
            }
            return deleted;
        } catch (IOException ex) {
            log.warn("Orphaned document sweep failed: {}", ex.getMessage());
            return 0;
        }
    }
}
