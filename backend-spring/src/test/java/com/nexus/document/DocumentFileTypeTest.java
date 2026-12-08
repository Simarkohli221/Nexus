package com.nexus.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.application.entity.DocumentType;
import com.nexus.support.TestDocuments;
import org.junit.jupiter.api.Test;

class DocumentFileTypeTest {

    @Test
    void recognisesContentNotNames() {
        assertThat(DocumentFileType.sniff(TestDocuments.textPdf("x"))).contains(DocumentFileType.PDF);
        assertThat(DocumentFileType.sniff(TestDocuments.png("x"))).contains(DocumentFileType.PNG);
        assertThat(DocumentFileType.sniff(TestDocuments.jpeg("x"))).contains(DocumentFileType.JPEG);
        assertThat(DocumentFileType.sniff("hello,csv".getBytes())).isEmpty();
        assertThat(DocumentFileType.sniff("GIF89a..".getBytes())).isEmpty();
        assertThat(DocumentFileType.sniff(new byte[] {'%', 'P'})).isEmpty();
        assertThat(DocumentFileType.sniff(null)).isEmpty();
    }

    @Test
    void displayNameKeepsOnlyASafeBaseName() {
        assertThat(DocumentService.displayName("Lab Cleared.pdf", DocumentType.LAB, DocumentFileType.PDF))
                .isEqualTo("Lab Cleared.pdf");
        assertThat(DocumentService.displayName("C:\\Users\\asha\\id.png", DocumentType.ID, DocumentFileType.PNG))
                .isEqualTo("id.png");
        assertThat(DocumentService.displayName("../../etc/passwd", DocumentType.ID, DocumentFileType.PDF))
                .isEqualTo("passwd");
        assertThat(DocumentService.displayName("a\u0000b\nc.pdf", DocumentType.ID, DocumentFileType.PDF))
                .isEqualTo("abc.pdf");
        assertThat(DocumentService.displayName(null, DocumentType.LIBRARY, DocumentFileType.JPEG))
                .isEqualTo("library.jpg");
        assertThat(DocumentService.displayName("..", DocumentType.LAB, DocumentFileType.PDF)).isEqualTo("lab.pdf");
        assertThat(DocumentService.displayName("x".repeat(300) + ".pdf", DocumentType.LAB, DocumentFileType.PDF))
                .hasSize(255).endsWith(".pdf");
    }
}
