package com.nexus.document;

/**
 * The uploaded file cannot be processed at all (corrupted, password-protected, oversized
 * image). The upload is refused with a 400 and the stored file is removed.
 */
public class UnprocessableDocumentException extends Exception {

    public UnprocessableDocumentException(String clientMessage) {
        super(clientMessage);
    }

    public UnprocessableDocumentException(String clientMessage, Throwable cause) {
        super(clientMessage, cause);
    }
}
