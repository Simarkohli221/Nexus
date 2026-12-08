package com.nexus.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.DocumentAnalysis;
import com.nexus.application.entity.DocumentType;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * {@code GET /api/zip/{id}} against PostgreSQL and the real private document storage.
 */
@PostgresIntegrationTest
class ZipIntegrationTest extends ApiTestSupport {

    @Autowired
    private DocumentStorage storage;

    private final List<String> storedKeys = new ArrayList<>();

    private Actor student;
    private Actor otherStudent;
    private Actor lab;
    private Actor hod;
    private Actor principal;

    @BeforeEach
    void setUp() {
        student = actor("Asha Student", Role.STUDENT);
        otherStudent = actor("Ravi Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
        hod = actor("Hod", Role.HOD);
        principal = actor("Principal", Role.PRINCIPAL);
    }

    @AfterEach
    void deleteFiles() {
        storedKeys.forEach(storage::deleteQuietly);
    }

    /** Creates an application over HTTP and attaches real stored files with these upload names. */
    private String applicationWithFiles(Actor owner, Map<DocumentType, String> names) throws IOException {
        ResponseEntity<JsonNode> created = call(HttpMethod.POST, "/applications", owner, null);
        String id = created.getBody().get("application").get("_id").asText();
        Map<DocumentType, String> keys = new LinkedHashMap<>();
        for (DocumentType type : names.keySet()) {
            String key = storage.store(new ByteArrayInputStream(content(type)));
            storedKeys.add(key);
            keys.put(type, key);
        }
        tx().executeWithoutResult(s -> {
            Application application = applications.findById(id).orElseThrow();
            keys.forEach((type, key) -> application.storeDocument(type, names.get(type), key,
                    type == DocumentType.ID ? "image/png" : "application/pdf", (long) content(type).length,
                    Instant.now(), DocumentAnalysis.completed("Clearance", "ok", List.of(), Instant.now())));
        });
        return id;
    }

    private static byte[] content(DocumentType type) {
        return ("%PDF-1.4 test content of the " + type.value() + " document").getBytes(StandardCharsets.UTF_8);
    }

    private ResponseEntity<byte[]> zip(String id, Actor actor) {
        HttpHeaders headers = new HttpHeaders();
        if (actor != null) {
            headers.setBearerAuth(actor.token());
        }
        return rest.exchange("/zip/" + id, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
    }

    private static Map<String, byte[]> entries(byte[] zip) throws IOException {
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                result.put(entry.getName(), in.readAllBytes());
            }
        }
        return result;
    }

    @Test
    void ownerGetsEveryStoredDocumentWithReadableNames() throws Exception {
        String id = applicationWithFiles(student, Map.of(
                DocumentType.ID, "Aadhaar Card.png",
                DocumentType.LIBRARY, "library receipt.pdf",
                DocumentType.LAB, "Lab clearance (signed).pdf"));

        ResponseEntity<byte[]> response = zip(id, student);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType().toString()).isEqualTo("application/zip");
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("application_" + id + ".zip");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        Map<String, byte[]> entries = entries(response.getBody());
        assertThat(entries.keySet()).containsExactly(
                "id - Aadhaar Card.png", "library - library receipt.pdf", "lab - Lab clearance (signed).pdf");
        assertThat(entries.get("library - library receipt.pdf")).isEqualTo(content(DocumentType.LIBRARY));
        assertThat(entries.get("id - Aadhaar Card.png")).isEqualTo(content(DocumentType.ID));
    }

    @Test
    void hostileUploadNamesBecomeSafeFlatEntries() throws Exception {
        String id = applicationWithFiles(student, Map.of(
                DocumentType.ID, "../../../../etc/passwd",
                DocumentType.LIBRARY, "C:\\Windows\\System32\\..\\evil.exe",
                DocumentType.LAB, "\u202Efdp.exe\r\n..."));

        Map<String, byte[]> entries = entries(zip(id, student).getBody());

        assertThat(entries).hasSize(3);
        for (String name : entries.keySet()) {
            assertThat(name).doesNotContain("/", "\\", "..", "\u0000", "\r", "\n", "\u202E", ":");
            assertThat(name).matches("(id|library|lab) - .+\\.(pdf|png)");
        }
        assertThat(entries.keySet()).contains("id - passwd.png", "library - evil.pdf");
        // The extension always reflects the verified content type, never the upload name.
        assertThat(entries.keySet()).noneMatch(n -> n.endsWith(".exe"));
        String all = String.join("|", entries.keySet()) + response(id);
        for (String key : storedKeys) {
            assertThat(all).doesNotContain(key);
        }
    }

    private String response(String id) {
        return zip(id, student).getHeaders().toString();
    }

    @Test
    void duplicateNamesAreMadeUnique() throws Exception {
        String id = applicationWithFiles(student, Map.of(
                DocumentType.LIBRARY, "scan.pdf", DocumentType.LAB, "scan.pdf"));
        // Same base name in different types stays distinct through the type prefix.
        assertThat(entries(zip(id, student).getBody()).keySet())
                .containsExactlyInAnyOrder("library - scan.pdf", "lab - scan.pdf");
        assertThat(new ArchiveEntryNames().fixed("a.pdf")).isEqualTo("a.pdf");
        ArchiveEntryNames names = new ArchiveEntryNames();
        assertThat(names.forDocument(DocumentType.LAB, "x.pdf", "application/pdf")).isEqualTo("lab - x.pdf");
        assertThat(names.forDocument(DocumentType.LAB, "X.PDF", "application/pdf")).isEqualTo("lab - X (2).pdf");
    }

    @Test
    void missingFilesAreSkippedAndListed() throws Exception {
        String id = applicationWithFiles(student, Map.of(
                DocumentType.ID, "id.png", DocumentType.LIBRARY, "library.pdf", DocumentType.LAB, "lab.pdf"));
        String labKey = jdbc.queryForObject("select storage_key from application_documents where application_id = ? "
                + "and type = 'lab'", String.class, id);
        Files.delete(storage.resolve(labKey));

        ResponseEntity<byte[]> response = zip(id, student);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, byte[]> entries = entries(response.getBody());
        assertThat(entries.keySet()).containsExactly("id - id.png", "library - library.pdf",
                DocumentArchiveService.MISSING_LIST);
        assertThat(new String(entries.get(DocumentArchiveService.MISSING_LIST), StandardCharsets.UTF_8))
                .contains("lab").doesNotContain(labKey);
    }

    @Test
    void anApplicationWithoutAnyFileGivesACleanError() {
        ResponseEntity<JsonNode> created = call(HttpMethod.POST, "/applications", student, null);
        String id = created.getBody().get("application").get("_id").asText();
        assertError(call(HttpMethod.GET, "/zip/" + id, student, null), HttpStatus.NOT_FOUND,
                "No documents available for this application");

        // Documents recorded but every file gone: same answer.
        String lost = pendingApplication(otherStudent);
        assertError(call(HttpMethod.GET, "/zip/" + lost, otherStudent, null), HttpStatus.NOT_FOUND,
                "No documents available for this application");
    }

    @Test
    void approvedApplicationIncludesItsCertificate() throws Exception {
        // pendingApplication's documents have no files: the ZIP holds the certificate and the missing list.
        String id = approvedApplication(student, lab, hod, principal);

        Map<String, byte[]> entries = entries(zip(id, student).getBody());

        assertThat(entries.keySet()).containsExactly("certificate_" + id + ".pdf", DocumentArchiveService.MISSING_LIST);
        assertThat(new String(entries.get("certificate_" + id + ".pdf"), 0, 5, StandardCharsets.US_ASCII))
                .isEqualTo("%PDF-");
    }

    @Test
    void accessFollowsOwnershipAndReviewStage() throws Exception {
        String id = applicationWithFiles(student, Map.of(DocumentType.ID, "id.png"));

        assertThat(zip(id, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertError(call(HttpMethod.GET, "/zip/" + id, otherStudent, null), HttpStatus.FORBIDDEN, "Not authorized");
        // Still at the lab stage: the HOD and principal have no business with it yet.
        assertError(call(HttpMethod.GET, "/zip/" + id, hod, null), HttpStatus.FORBIDDEN, "Not authorized");
        assertError(call(HttpMethod.GET, "/zip/" + id, principal, null), HttpStatus.FORBIDDEN, "Not authorized");
        assertThat(zip(id, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertError(call(HttpMethod.GET, "/zip/not-an-id", student, null), HttpStatus.BAD_REQUEST,
                "Invalid application id");
        assertError(call(HttpMethod.GET, "/zip/" + ObjectIdGenerator.generate(), student, null),
                HttpStatus.NOT_FOUND, "Application not found");
    }
}
