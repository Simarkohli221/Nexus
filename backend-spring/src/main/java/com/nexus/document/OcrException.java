package com.nexus.document;

/**
 * The OCR engine failed on a valid file (missing language data, native library error).
 * The document is kept and its analysis is marked failed.
 */
public class OcrException extends Exception {

    public OcrException(String message, Throwable cause) {
        super(message, cause);
    }
}
