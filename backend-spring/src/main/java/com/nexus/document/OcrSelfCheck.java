package com.nexus.document;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Checks OCR once after startup, in the background, and logs a clear warning if it fails.
 */
@Component
@RequiredArgsConstructor
public class OcrSelfCheck {

    private final TextExtractor extractor;

    @EventListener(ApplicationReadyEvent.class)
    public void check() {
        Thread thread = new Thread(extractor::selfTest, "ocr-self-check");
        thread.setDaemon(true);
        thread.start();
    }
}
