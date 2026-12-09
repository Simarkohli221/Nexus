package com.nexus.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher();

    @Test
    void hashesWithBcrypt2bCost10() {
        String hash = hasher.hash("correct horse");
        assertThat(hash).startsWith("$2b$10$").hasSize(60);
        assertThat(hash).doesNotContain("correct horse");
        assertThat(hasher.hash("correct horse")).as("random salt").isNotEqualTo(hash);
    }

    @Test
    void verifiesOwnHashes() {
        String hash = hasher.hash("correct horse");
        assertThat(hasher.matches("correct horse", hash)).isTrue();
        assertThat(hasher.matches("correct horsE", hash)).isFalse();
        assertThat(hasher.matches("", hash)).isFalse();
    }

    @Test
    void verifiesExistingBcryptjs2bHashes() {
        assertThat(hasher.matches(BcryptjsVectors.PASSWORD, BcryptjsVectors.HASH_2B)).isTrue();
        assertThat(hasher.matches("wrong-password", BcryptjsVectors.HASH_2B)).isFalse();
    }

    @Test
    void verifiesBcrypt2aAnd2yHashes() {
        assertThat(hasher.matches(BcryptjsVectors.PASSWORD, BcryptjsVectors.HASH_2A)).isTrue();
        String as2y = "$2y$" + BcryptjsVectors.HASH_2B.substring(4);
        assertThat(hasher.matches(BcryptjsVectors.PASSWORD, as2y)).isTrue();
    }

    @Test
    void longPasswordsBehaveLikeBcryptjs() {
        assertThat(hasher.matches("x".repeat(80), BcryptjsVectors.HASH_80_X)).isTrue();
        assertThat(hasher.matches("x".repeat(72), BcryptjsVectors.HASH_80_X)).isTrue();
        assertThat(hasher.matches("x".repeat(71), BcryptjsVectors.HASH_80_X)).isFalse();
    }

    @Test
    void rejectsNewPasswordsOver72Bytes() {
        assertThatThrownBy(() -> hasher.hash("x".repeat(73))).isInstanceOf(IllegalArgumentException.class);
        assertThat(PasswordHasher.exceedsMaxLength("é".repeat(37))).as("74 UTF-8 bytes").isTrue();
        assertThat(hasher.hash("x".repeat(72))).startsWith("$2b$");
    }

    @Test
    void unusableHashesNeverMatch() {
        assertThat(hasher.matches("anything", null)).isFalse();
        assertThat(hasher.matches(null, BcryptjsVectors.HASH_2B)).isFalse();
        assertThat(hasher.matches("anything", "plain-text-password")).isFalse();
        assertThat(hasher.matches("anything", "$2b$10$tooShort")).isFalse();
        assertThat(hasher.matchesDummy("anything")).isFalse();
    }
}
