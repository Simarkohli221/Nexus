package com.nexus.document;

import com.nexus.ai.AiAnalysisException;
import com.nexus.ai.AiDocumentAnalysis;
import com.nexus.ai.OpenRouterClient;
import com.nexus.application.entity.DocumentAnalysis;
import java.nio.file.Path;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * OCR + AI for one stored file. Runs outside any transaction and never touches the
 * database, so a slow or failing OCR engine or provider cannot leave an application
 * half-updated. Every outcome is a {@link DocumentAnalysis}; only an unusable file throws.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentAnalyzer {

    private final TextExtractor extractor;
    private final OpenRouterClient openRouter;
    private final DocumentProperties properties;
    private final Clock clock;

    /**
     * @throws UnprocessableDocumentException the file is not a readable PDF or image
     */
    public DocumentAnalysis analyze(Path file, DocumentFileType type) throws UnprocessableDocumentException {
        String text;
        try {
            text = extractor.extract(file, type);
        } catch (OcrException ex) {
            log.warn("OCR failed: {}", ex.getCause() == null ? ex.getMessage() : ex.getCause().toString());
            return DocumentAnalysis.failed("Text extraction failed", clock.instant());
        }
        if (text.strip().length() < properties.ocr().minTextChars()) {
            return DocumentAnalysis.unreadable(clock.instant());
        }
        try {
            AiDocumentAnalysis ai = openRouter.analyze(text);
            return DocumentAnalysis.completed(ai.documentType(), ai.summary(), ai.issues(), clock.instant());
        } catch (AiAnalysisException ex) {
            return DocumentAnalysis.failed(ex.getMessage(), clock.instant());
        }
    }
}
