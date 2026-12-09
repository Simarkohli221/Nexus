package com.nexus.certificate;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaskingTest {

    @Test
    void namesKeepFirstNameAndLastInitial() {
        assertThat(Masking.name("Asha Rao Kumar")).isEqualTo("Asha K.");
        assertThat(Masking.name("  asha   rao ")).isEqualTo("asha R.");
        assertThat(Masking.name("Asha")).isEqualTo("Asha");
        assertThat(Masking.name("")).isEmpty();
        assertThat(Masking.name(null)).isEmpty();
    }

    @Test
    void emailsKeepTwoCharactersAndTheDomain() {
        assertThat(Masking.email("asha.rao@college.edu")).isEqualTo("as***@college.edu");
        assertThat(Masking.email("ab@college.edu")).isEqualTo("a***@college.edu");
        assertThat(Masking.email("a@college.edu")).isEqualTo("a***@college.edu");
        assertThat(Masking.email("no-at-sign")).isEqualTo("***");
        assertThat(Masking.email(null)).isEmpty();
    }
}
