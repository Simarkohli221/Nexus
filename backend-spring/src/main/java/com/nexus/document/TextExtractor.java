package com.nexus.document;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import lombok.extern.slf4j.Slf4j;
import net.sourceforge.tess4j.ITessAPI;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.TesseractException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/**
 * Text extraction, following the Node backend: a PDF's text layer when it has enough text,
 * otherwise OCR of its rendered pages; images are normalised (resized to 1200 px wide,
 * greyscale, threshold 150) and OCR'd with page segmentation mode 6.
 *
 * <p>Uses Tess4J (bundled native library on Windows x64; libtesseract 5 on Linux/macOS)
 * and the {@code eng.traineddata} in {@code nexus.documents.ocr.tessdata-path}; the
 * Tesseract command-line tool is not needed. At most {@code max-concurrent} OCR jobs run
 * at once. Nothing here touches the database.
 */
@Slf4j
@Component
public class TextExtractor {

    private static final int NODE_IMAGE_WIDTH = 1200;
    private static final int NODE_THRESHOLD = 150;

    private final DocumentProperties.Ocr settings;
    private final Semaphore ocrSlots;

    public TextExtractor(DocumentProperties properties) {
        this.settings = properties.ocr();
        this.ocrSlots = new Semaphore(settings.maxConcurrent(), true);
        Path data = Path.of(settings.tessdataPath(), settings.language() + ".traineddata");
        if (Files.isRegularFile(data)) {
            log.info("OCR language data: {}", data.toAbsolutePath().normalize());
        } else {
            log.warn("OCR language data not found at {}: OCR will fail and analyses will be marked failed "
                    + "(set NEXUS_TESSDATA_PATH)", data.toAbsolutePath().normalize());
        }
    }

    /**
     * @throws UnprocessableDocumentException the file is not a readable PDF/image
     * @throws OcrException                   the OCR engine itself failed
     */
    public String extract(Path file, DocumentFileType type) throws UnprocessableDocumentException, OcrException {
        return type == DocumentFileType.PDF ? extractPdf(file) : normalize(ocr(preprocess(readImage(file)), 6));
    }

    // --- PDF ----------------------------------------------------------------------------

    private String extractPdf(Path file) throws UnprocessableDocumentException, OcrException {
        try (PDDocument pdf = Loader.loadPDF(file.toFile())) {
            if (pdf.getNumberOfPages() == 0) {
                throw new UnprocessableDocumentException("PDF has no pages");
            }
            if (pdf.isEncrypted()) {
                pdf.setAllSecurityToBeRemoved(true);
            }
            String text = new PDFTextStripper().getText(pdf);
            if (text != null && text.strip().length() > settings.pdfTextMinChars()) {
                return normalize(text);
            }
            // Scanned PDF: OCR the rendered pages.
            PDFRenderer renderer = new PDFRenderer(pdf);
            int pages = Math.min(pdf.getNumberOfPages(), settings.maxPdfPages());
            StringBuilder ocrText = new StringBuilder();
            for (int page = 0; page < pages; page++) {
                BufferedImage image = renderer.renderImageWithDPI(page, settings.pdfRenderDpi(), ImageType.GRAY);
                ocrText.append(ocr(image, 3)).append('\n');
            }
            return normalize(ocrText.toString());
        } catch (InvalidPasswordException ex) {
            throw new UnprocessableDocumentException("Password-protected PDFs are not supported", ex);
        } catch (IOException | RuntimeException ex) {
            throw new UnprocessableDocumentException("File is corrupted or could not be read", ex);
        }
    }

    // --- images -------------------------------------------------------------------------

    private BufferedImage readImage(Path file) throws UnprocessableDocumentException {
        try (ImageInputStream input = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                throw new UnprocessableDocumentException("File is corrupted or could not be read");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > settings.maxImagePixels()) {
                    throw new UnprocessableDocumentException("Image dimensions are too large");
                }
                BufferedImage image = reader.read(0);
                if (image == null) {
                    throw new UnprocessableDocumentException("File is corrupted or could not be read");
                }
                return image;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ex) {
            throw new UnprocessableDocumentException("File is corrupted or could not be read", ex);
        }
    }

    /** Node (sharp): resize to 1200 px wide, greyscale, threshold 150. */
    static BufferedImage preprocess(BufferedImage source) {
        int width = NODE_IMAGE_WIDTH;
        int height = Math.max(1, (int) Math.round((double) source.getHeight() * width / source.getWidth()));
        BufferedImage grey = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = grey.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(source, 0, 0, width, height, java.awt.Color.WHITE, null);
        } finally {
            g.dispose();
        }
        BufferedImage binary = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        var in = grey.getRaster();
        var out = binary.getRaster();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                out.setSample(x, y, 0, in.getSample(x, y, 0) >= NODE_THRESHOLD ? 255 : 0);
            }
        }
        return binary;
    }

    // --- OCR ----------------------------------------------------------------------------

    private String ocr(BufferedImage image, int pageSegMode) throws OcrException {
        try {
            ocrSlots.acquire();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new OcrException("Interrupted while waiting for OCR", ex);
        }
        try {
            // Tesseract instances are not thread-safe: one per call.
            Tesseract tesseract = new Tesseract();
            tesseract.setDatapath(settings.tessdataPath());
            tesseract.setLanguage(settings.language());
            tesseract.setPageSegMode(pageSegMode);
            tesseract.setOcrEngineMode(ITessAPI.TessOcrEngineMode.OEM_LSTM_ONLY);
            return tesseract.doOCR(image);
        } catch (TesseractException | RuntimeException | LinkageError ex) {
            throw new OcrException("OCR failed", ex);
        } catch (VirtualMachineError ex) {
            throw ex;
        } catch (Error ex) {
            // JNA reports native crashes (for example "Invalid memory access") as java.lang.Error.
            throw new OcrException("OCR engine failed natively", ex);
        } finally {
            ocrSlots.release();
        }
    }

    /**
     * OCRs a small generated image once, so a broken OCR installation is reported at
     * startup rather than on the first upload.
     *
     * @return whether OCR works
     */
    public boolean selfTest() {
        BufferedImage image = new BufferedImage(900, 160, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, 900, 160);
            g.setColor(java.awt.Color.BLACK);
            g.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 56));
            g.drawString("NEXUS OCR CHECK", 20, 105);
        } finally {
            g.dispose();
        }
        try {
            String text = ocr(image, 7);
            if (text.toUpperCase(java.util.Locale.ROOT).contains("OCR")) {
                log.info("OCR self-check passed");
                return true;
            }
            log.warn("OCR self-check could not read its test image");
        } catch (OcrException ex) {
            log.warn("OCR is not working ({}): image and scanned-PDF analyses will be marked failed. On Windows "
                    + "this is usually an outdated MSVC runtime bundled with the JDK (bin\\msvcp140.dll older "
                    + "than 14.40); use a newer JDK build. Java {} at {}", ex.getCause(),
                    System.getProperty("java.version"), System.getProperty("java.home"));
        }
        return false;
    }

    /** Node: drop non-ASCII noise and collapse whitespace. */
    static String normalize(String text) {
        return text == null ? "" : text.replaceAll("[^\\x20-\\x7E\\n\\t\\r]", "")
                .replaceAll("[ \\t\\x0B\\f\\r]+", " ")
                .replaceAll(" ?\\n ?", "\n")
                .replaceAll("\\n{2,}", "\n")
                .strip();
    }
}
