package com.nexus.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.application.entity.DocumentType;
import org.junit.jupiter.api.Test;

class ArchiveEntryNamesTest {

    @Test
    void cleansNamesWithoutLosingTheUsefulPart() {
        assertThat(ArchiveEntryNames.clean("../../etc/passwd", "id")).isEqualTo("passwd");
        assertThat(ArchiveEntryNames.clean("C:\\Users\\me\\receipt.pdf", "id")).isEqualTo("receipt");
        assertThat(ArchiveEntryNames.clean("...", "lab")).isEqualTo("lab");
        assertThat(ArchiveEntryNames.clean("", "lab")).isEqualTo("lab");
        assertThat(ArchiveEntryNames.clean(null, "lab")).isEqualTo("lab");
        assertThat(ArchiveEntryNames.clean("CON.pdf", "lab")).isEqualTo("lab_CON");
        assertThat(ArchiveEntryNames.clean("a<b>c:d\"e|f?g*h.pdf", "lab")).isEqualTo("a_b_c_d_e_f_g_h");
        assertThat(ArchiveEntryNames.clean("x".repeat(500) + ".pdf", "lab")).hasSize(ArchiveEntryNames.MAX_CHARS);
        assertThat(ArchiveEntryNames.clean("Résumé – स्कैन.pdf", "lab")).isEqualTo("Résumé – स्कैन");
    }

    @Test
    void extensionFollowsTheVerifiedContentType() {
        ArchiveEntryNames names = new ArchiveEntryNames();
        assertThat(names.forDocument(DocumentType.ID, "photo.exe", "image/jpeg")).isEqualTo("id - photo.jpg");
        assertThat(names.forDocument(DocumentType.ID, "photo.exe", "image/jpeg")).isEqualTo("id - photo (2).jpg");
        assertThat(names.forDocument(DocumentType.LAB, "x", "text/html")).isEqualTo("lab - x.bin");
    }
}
