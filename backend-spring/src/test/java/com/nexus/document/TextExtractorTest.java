package com.nexus.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.support.TestDocuments;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

/**
 * Real PDFBox and Tess4J (with ./tessdata/eng.traineddata) on generated files.
 */
class TextExtractorTest {

    static final String TESSDATA = "tessdata";

    @TempDir
    Path dir;

    static DocumentProperties properties(String tessdata, long maxPixels) {
        return new DocumentProperties("unused", DataSize.ofMegabytes(5),
                new DocumentProperties.OrphanSweep(true, Duration.ofHours(6), "0 0 3 * * *"),
                new DocumentProperties.Ocr(tessdata, "eng", 20, 50, 5, 200, maxPixels, 2));
    }

    private final TextExtractor extractor = new TextExtractor(properties(TESSDATA, 40_000_000L));

    private Path file(byte[] bytes) throws Exception {
        return Files.write(Files.createTempFile(dir, "doc", ".bin"), bytes);
    }

    @Test
    void languageDataIsPresent() {
        assertThat(Path.of(TESSDATA, "eng.traineddata")).isRegularFile();
    }

    @Test
    void pdfTextLayerIsUsedDirectly() throws Exception {
        String text = extractor.extract(file(TestDocuments.textPdf("Library Receipt", "Student: Asha Rao",
                "All books returned on 12 May 2026")), DocumentFileType.PDF);
        assertThat(text).contains("Library Receipt", "Asha Rao", "All books returned");
    }

    @Test
    void scannedPdfFallsBackToOcr() throws Exception {
        String text = extractor.extract(file(TestDocuments.scannedPdf("LABORATORY CLEARANCE", "ASHA RAO")),
                DocumentFileType.PDF);
        assertThat(text.toUpperCase()).contains("LABORATORY", "CLEARANCE");
    }

    @Test
    void pngIsOcrd() throws Exception {
        String text = extractor.extract(file(TestDocuments.png("STUDENT IDENTITY CARD", "ROLL 2023800048")),
                DocumentFileType.PNG);
        assertThat(text.toUpperCase()).contains("IDENTITY", "CARD");
    }

    @Test
    void jpegIsOcrd() throws Exception {
        String text = extractor.extract(file(TestDocuments.jpeg("FEE RECEIPT PAID")), DocumentFileType.JPEG);
        assertThat(text.toUpperCase()).contains("RECEIPT");
    }

    @Test
    void blankImageYieldsNoUsefulText() throws Exception {
        assertThat(extractor.extract(file(TestDocuments.blankPng()), DocumentFileType.PNG).strip().length())
                .isLessThan(20);
    }

    @Test
    void corruptedFilesAreUnprocessable() {
        assertThatThrownBy(() -> extractor.extract(file(TestDocuments.corruptPdf()), DocumentFileType.PDF))
                .isInstanceOf(UnprocessableDocumentException.class).hasMessage("File is corrupted or could not be read");
        assertThatThrownBy(() -> extractor.extract(file(TestDocuments.corruptPng()), DocumentFileType.PNG))
                .isInstanceOf(UnprocessableDocumentException.class).hasMessage("File is corrupted or could not be read");
    }

    @Test
    void passwordProtectedPdfIsUnprocessable() {
        assertThatThrownBy(() -> extractor.extract(file(TestDocuments.passwordProtectedPdf()), DocumentFileType.PDF))
                .isInstanceOf(UnprocessableDocumentException.class)
                .hasMessage("Password-protected PDFs are not supported");
    }

    @Test
    void oversizedImageIsRefusedBeforeDecoding() {
        TextExtractor strict = new TextExtractor(properties(TESSDATA, 1000));
        assertThatThrownBy(() -> strict.extract(file(TestDocuments.png("BIG")), DocumentFileType.PNG))
                .isInstanceOf(UnprocessableDocumentException.class).hasMessage("Image dimensions are too large");
    }

    @Test
    void missingLanguageDataIsAnOcrFailure() {
        TextExtractor broken = new TextExtractor(properties(dir.resolve("no-tessdata").toString(), 40_000_000L));
        assertThatThrownBy(() -> broken.extract(file(TestDocuments.png("TEXT")), DocumentFileType.PNG))
                .isInstanceOf(OcrException.class);
    }

    @Test
    void selfTestPassesWithWorkingOcrAndFailsWithout() {
        assertThat(extractor.selfTest()).isTrue();
        assertThat(new TextExtractor(properties(dir.resolve("none").toString(), 40_000_000L)).selfTest()).isFalse();
    }

    @Test
    void normalizeDropsNoiseLikeNode() {
        assertThat(TextExtractor.normalize("  Asha\u00a0Rao \t ID:\u0007 42 \n\n\n Dept  ")).isEqualTo("AshaRao ID: 42\nDept");
    }
}
