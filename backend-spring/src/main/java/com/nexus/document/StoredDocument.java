package com.nexus.document;

import java.nio.file.Path;

/**
 * A document file ready to be streamed to an authorised caller.
 */
public record StoredDocument(String name, String contentType, long size, Path path) {
}
