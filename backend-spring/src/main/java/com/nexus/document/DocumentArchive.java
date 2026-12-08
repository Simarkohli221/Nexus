package com.nexus.document;

import java.nio.file.Path;
import java.util.List;

/**
 * What goes into an application's ZIP: files resolved inside private storage (never paths
 * taken from the database or the client), generated entries, and the documents that could
 * not be included.
 */
record DocumentArchive(String fileName, List<FileEntry> files, List<BytesEntry> generated, List<String> missing) {

    record FileEntry(String name, Path path) {
    }

    record BytesEntry(String name, byte[] content) {
    }

    boolean isEmpty() {
        return files.isEmpty() && generated.isEmpty();
    }
}
