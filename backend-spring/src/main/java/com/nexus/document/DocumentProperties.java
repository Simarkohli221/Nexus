package com.nexus.document;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Document upload, storage and OCR settings ({@code nexus.documents.*}).
 *
 * @param storageDir  private directory for uploaded files; never served statically
 * @param maxFileSize largest accepted upload (5 MB, as multer in the Node backend)
 * @param orphanSweep removal of stored files no document refers to any more
 * @param ocr         Tess4J settings
 */
@Validated
@ConfigurationProperties(prefix = "nexus.documents")
public record DocumentProperties(
        @NotBlank String storageDir,
        @NotNull DataSize maxFileSize,
        @Valid @NotNull OrphanSweep orphanSweep,
        @Valid @NotNull Ocr ocr) {

    /**
     * @param minAge files younger than this are never removed (an upload may still be in progress)
     * @param cron   when the sweep runs
     */
    public record OrphanSweep(boolean enabled, @NotNull Duration minAge, @NotBlank String cron) {
    }

    /**
     * @param tessdataPath    directory containing {@code eng.traineddata}
     * @param language        Tesseract language
     * @param minTextChars    fewer extracted characters than this means "no readable text" (Node: 20)
     * @param pdfTextMinChars a PDF text layer shorter than this falls back to OCR (Node: 50)
     * @param maxPdfPages     pages OCR'd from a scanned PDF
     * @param pdfRenderDpi    resolution for rendering scanned PDF pages
     * @param maxImagePixels  images larger than this are refused (decompression-bomb guard)
     * @param maxConcurrent   OCR jobs running at once; others wait
     */
    public record Ocr(
            @NotBlank String tessdataPath,
            @NotBlank String language,
            @Min(1) int minTextChars,
            @Min(1) int pdfTextMinChars,
            @Min(1) @Max(50) int maxPdfPages,
            @Min(72) @Max(600) int pdfRenderDpi,
            @Min(1) long maxImagePixels,
            @Min(1) @Max(16) int maxConcurrent) {
    }
}
