package com.nexus.document;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Private file storage on the local disk. Files are named by a random 256-bit hex key, so
 * names are not guessable and carry nothing from the client. The directory is outside
 * every statically served location and is only read through the authenticated download
 * endpoint.
 */
@Slf4j
@Component
public class DocumentStorage {

    private static final Pattern KEY = Pattern.compile("^[0-9a-f]{64}$");
    private static final String TEMP_PREFIX = ".upload-";

    private final SecureRandom random = new SecureRandom();
    private final Path root;

    public DocumentStorage(DocumentProperties properties) {
        this.root = Path.of(properties.storageDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot create document storage directory " + root, ex);
        }
        log.info("Document storage directory: {}", root);
    }

    /** Copies the stream into storage and returns the new file's key. */
    public String store(InputStream content) throws IOException {
        String key = newKey();
        Path temp = Files.createTempFile(root, TEMP_PREFIX, ".tmp");
        try {
            Files.copy(content, temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, resolve(key), StandardCopyOption.ATOMIC_MOVE);
            return key;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** The file of a key. Fails for a malformed key, so no path outside storage can be reached. */
    public Path resolve(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Malformed storage key");
        }
        Path path = root.resolve(key).normalize();
        if (!path.getParent().equals(root)) {
            throw new IllegalArgumentException("Storage key outside storage directory");
        }
        return path;
    }

    public boolean exists(String key) {
        return Files.isRegularFile(resolve(key));
    }

    /** Deletes a stored file; a failure is logged, never thrown (the sweeper retries later). */
    public void deleteQuietly(String key) {
        if (key == null) {
            return;
        }
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException | IllegalArgumentException ex) {
            log.warn("Could not delete stored document {}: {}", key, ex.getMessage());
        }
    }

    /** Keys of stored files (and leftover temp files) last modified before the given instant. */
    public List<String> keysOlderThan(Instant cutoff) throws IOException {
        List<String> keys = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(root)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (Files.isRegularFile(file) && Files.getLastModifiedTime(file).toInstant().isBefore(cutoff)) {
                    if (KEY.matcher(name).matches()) {
                        keys.add(name);
                    } else if (name.startsWith(TEMP_PREFIX)) {
                        Files.deleteIfExists(file);
                    }
                }
            }
        }
        return keys;
    }

    public Path root() {
        return root;
    }

    private String newKey() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
