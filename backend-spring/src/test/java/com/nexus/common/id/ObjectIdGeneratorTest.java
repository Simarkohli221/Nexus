package com.nexus.common.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ObjectIdGeneratorTest {

    @Test
    void generatesLowercaseHex24() {
        String id = ObjectIdGenerator.generate();
        assertThat(id).hasSize(24).matches("[0-9a-f]{24}");
        assertThat(ObjectIdGenerator.isValid(id)).isTrue();
    }

    @Test
    void generatesUniqueIds() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 100_000; i++) {
            ids.add(ObjectIdGenerator.generate());
        }
        assertThat(ids).hasSize(100_000);
    }

    @Test
    void encodesCreationTimeLikeMongo() {
        Instant time = Instant.parse("2026-04-24T18:00:00Z");
        assertThat(ObjectIdGenerator.timestampOf(ObjectIdGenerator.generate(time))).isEqualTo(time);
    }

    @Test
    void acceptsExistingMongoIds() {
        // Student id taken from the repository's Dues.csv sample.
        String mongoId = "69ebac2fdb4204efbb954b42";
        assertThat(ObjectIdGenerator.isValid(mongoId)).isTrue();
        assertThat(ObjectIdGenerator.timestampOf(mongoId)).isEqualTo(Instant.ofEpochSecond(0x69ebac2fL));
    }

    @Test
    void rejectsInvalidIds() {
        assertThat(ObjectIdGenerator.isValid(null)).isFalse();
        assertThat(ObjectIdGenerator.isValid("")).isFalse();
        assertThat(ObjectIdGenerator.isValid("69EBAC2FDB4204EFBB954B42")).isFalse();
        assertThat(ObjectIdGenerator.isValid("69ebac2fdb4204efbb954b4")).isFalse();
        assertThat(ObjectIdGenerator.isValid("69ebac2fdb4204efbb954b4z")).isFalse();
        assertThatThrownBy(() -> ObjectIdGenerator.timestampOf("bad")).isInstanceOf(IllegalArgumentException.class);
    }
}
