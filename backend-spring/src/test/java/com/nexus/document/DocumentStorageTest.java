package com.nexus.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

class DocumentStorageTest {

    @TempDir
    Path dir;

    private DocumentStorage storage() {
        DocumentProperties base = TextExtractorTest.properties("tessdata", 1);
        return new DocumentStorage(new DocumentProperties(dir.resolve("docs").toString(), DataSize.ofMegabytes(5),
                base.orphanSweep(), base.ocr()));
    }

    @Test
    void storesUnderRandomOpaqueKeys() throws Exception {
        DocumentStorage storage = storage();
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            keys.add(storage.store(new ByteArrayInputStream(("file " + i).getBytes())));
        }
        assertThat(keys).hasSize(20).allSatisfy(k -> assertThat(k).matches("[0-9a-f]{64}"));
        String key = keys.iterator().next();
        assertThat(storage.resolve(key)).isRegularFile().hasParent(storage.root());
        assertThat(storage.root()).isEqualTo(dir.resolve("docs").toAbsolutePath().normalize());
        try (var files = Files.list(storage.root())) {
            assertThat(files.map(p -> p.getFileName().toString())).allMatch(n -> n.matches("[0-9a-f]{64}"));
        }
    }

    @Test
    void rejectsKeysThatCouldEscapeStorage() {
        DocumentStorage storage = storage();
        for (String bad : new String[] {null, "", "../etc/passwd", "..\\..\\x", "ABC", "a".repeat(63),
                "../" + "a".repeat(61)}) {
            assertThatThrownBy(() -> storage.resolve(bad)).as(String.valueOf(bad))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void deleteIsQuietAndOldFilesAreListed() throws Exception {
        DocumentStorage storage = storage();
        String old = storage.store(new ByteArrayInputStream("old".getBytes()));
        String recent = storage.store(new ByteArrayInputStream("new".getBytes()));
        Files.setLastModifiedTime(storage.resolve(old), FileTime.from(Instant.now().minusSeconds(3600)));
        Path leftoverTemp = Files.writeString(storage.root().resolve(".upload-123.tmp"), "partial");
        Files.setLastModifiedTime(leftoverTemp, FileTime.from(Instant.now().minusSeconds(3600)));

        assertThat(storage.keysOlderThan(Instant.now().minusSeconds(60))).containsExactly(old);
        assertThat(leftoverTemp).doesNotExist();

        storage.deleteQuietly(old);
        storage.deleteQuietly(old);
        storage.deleteQuietly("../not-a-key");
        storage.deleteQuietly(null);
        assertThat(storage.exists(old)).isFalse();
        assertThat(storage.exists(recent)).isTrue();
    }
}
