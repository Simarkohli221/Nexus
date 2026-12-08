package com.nexus.document;

import static com.nexus.support.OpenRouterStub.analysis;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.auth.JwtService;
import com.nexus.auth.PasswordHasher;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.OpenRouterStub;
import com.nexus.support.OpenRouterStub.Reply;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.support.TestDocuments;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * Document upload, OCR, AI analysis and download over real HTTP against PostgreSQL, with
 * real file storage, PDFBox and Tess4J. Only OpenRouter is replaced, by a local HTTP stub.
 */
@PostgresIntegrationTest
class DocumentIntegrationTest {

    private static final OpenRouterStub stub = new OpenRouterStub();
    private static final Path storageDir = tempDir();

    private static final byte[] ID_PDF = TestDocuments.textPdf("STUDENT IDENTITY CARD", "Name: Asha Rao",
            "Roll number 2023800048, Computer Engineering");
    private static final byte[] LIBRARY_PDF = TestDocuments.textPdf("LIBRARY RECEIPT", "Student: Asha Rao",
            "All borrowed books returned on 12 May 2026");
    private static final byte[] LAB_PDF = TestDocuments.textPdf("LABORATORY CLEARANCE", "Student: Asha Rao",
            "Equipment returned, signed by lab in-charge");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("nexus.ai.openrouter.base-url", stub::baseUrl);
        registry.add("nexus.ai.openrouter.api-key", () -> "test-openrouter-key");
        registry.add("nexus.ai.openrouter.read-timeout", () -> "1500ms");
        registry.add("nexus.documents.storage-dir", storageDir::toString);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordHasher hasher;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private OrphanDocumentSweeper sweeper;

    @Autowired
    private DocumentStorage storage;

    private final ObjectMapper mapper = new ObjectMapper();
    private static String passwordHash;
    private final List<String> createdUsers = new ArrayList<>();

    private Actor student;
    private Actor otherStudent;
    private Actor lab;
    private Actor hod;

    record Actor(String id, String token) {
    }

    @BeforeEach
    void setUp() {
        stub.reset();
        stub.respond(DocumentIntegrationTest::byDocumentText);
        if (passwordHash == null) {
            passwordHash = hasher.hash("secret123");
        }
        student = actor(Role.STUDENT);
        otherStudent = actor(Role.STUDENT);
        lab = actor(Role.LAB);
        hod = actor(Role.HOD);
    }

    @AfterEach
    void cleanUp() throws IOException {
        for (String id : createdUsers) {
            jdbc.update("delete from applications where student_id = ?", id);
            jdbc.update("delete from dues where student_id = ?", id);
        }
        users.deleteAllById(createdUsers);
        try (Stream<Path> files = Files.list(storageDir)) {
            for (Path file : files.toList()) {
                Files.deleteIfExists(file);
            }
        }
    }

    @AfterAll
    static void stopStub() {
        stub.close();
    }

    // --- helpers ------------------------------------------------------------------------

    /** Answers like a model would, based on the OCR text it receives. */
    static Reply byDocumentText(String requestBody) {
        if (requestBody.contains("IDENTITY")) {
            return Reply.ok(analysis("ID Card", "ID card of Asha Rao, Computer Engineering"));
        }
        if (requestBody.contains("LIBRARY")) {
            return Reply.ok(analysis("Library Receipt", "Library receipt for Asha Rao, all books returned"));
        }
        if (requestBody.contains("LABORATORY")) {
            return Reply.ok(analysis("Lab Clearance", "Lab clearance for Asha Rao", "Signature slightly faint"));
        }
        return Reply.ok(analysis("Unknown", "Unrecognised document"));
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("nexus-doc-test");
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private Actor actor(Role role) {
        User user = users.saveAndFlush(new User(role.value() + " user",
                role.value() + "." + ObjectIdGenerator.generate() + "@college.edu", passwordHash, role));
        createdUsers.add(user.getId());
        return new Actor(user.getId(), jwtService.issue(user.getId(), role));
    }

    private HttpHeaders auth(Actor actor) {
        HttpHeaders headers = new HttpHeaders();
        if (actor != null) {
            headers.setBearerAuth(actor.token());
        }
        return headers;
    }

    private ResponseEntity<JsonNode> json(HttpMethod method, String path, Actor actor) {
        return rest.exchange(path, method, new HttpEntity<>(auth(actor)), JsonNode.class);
    }

    private String newApplication(Actor actor) {
        ResponseEntity<JsonNode> response = json(HttpMethod.POST, "/applications", actor);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("application").get("_id").asText();
    }

    private ResponseEntity<JsonNode> upload(String appId, Actor actor, String type, byte[] content, String filename,
                                            String contentType) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        if (type != null) {
            body.add("type", type);
        }
        if (content != null) {
            HttpHeaders part = new HttpHeaders();
            part.setContentType(MediaType.parseMediaType(contentType));
            body.add("document", new HttpEntity<>(new ByteArrayResource(content) {
                @Override
                public String getFilename() {
                    return filename;
                }
            }, part));
        }
        HttpHeaders headers = auth(actor);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return rest.exchange("/applications/" + appId + "/upload", HttpMethod.POST, new HttpEntity<>(body, headers),
                JsonNode.class);
    }

    private ResponseEntity<JsonNode> uploadPdf(String appId, String type, byte[] pdf) {
        return upload(appId, student, type, pdf, type + "-document.pdf", "application/pdf");
    }

    private void uploadAll(String appId) {
        assertThat(uploadPdf(appId, "id", ID_PDF).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(uploadPdf(appId, "library", LIBRARY_PDF).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(uploadPdf(appId, "lab", LAB_PDF).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<byte[]> download(String appId, String type, Actor actor) {
        return rest.exchange("/applications/" + appId + "/documents/" + type, HttpMethod.GET,
                new HttpEntity<>(auth(actor)), byte[].class);
    }

    private ResponseEntity<JsonNode> approve(String appId, Actor actor) {
        return json(HttpMethod.PUT, "/applications/" + appId + "/approve", actor);
    }

    private ResponseEntity<JsonNode> reanalyze(String appId, String type, Actor actor) {
        return json(HttpMethod.POST, "/applications/" + appId + "/documents/" + type + "/analyze", actor);
    }

    private String message(ResponseEntity<byte[]> response) throws IOException {
        return mapper.readTree(response.getBody()).get("message").asText();
    }

    private static void assertError(ResponseEntity<JsonNode> response, HttpStatus status, String message) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody().get("message").asText()).isEqualTo(message);
    }

    private static Set<String> storedFiles() {
        try (Stream<Path> files = Files.list(storageDir)) {
            return files.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private int documentRows(String appId) {
        return jdbc.queryForObject("select count(*) from application_documents where application_id = ?",
                Integer.class, appId);
    }

    private String storageKey(String appId, String type) {
        return jdbc.queryForObject("select storage_key from application_documents where application_id = ? "
                + "and type = ?", String.class, appId, type);
    }

    private static JsonNode document(JsonNode application, String type) {
        for (JsonNode d : application.get("documents")) {
            if (d.get("type").asText().equals(type)) {
                return d;
            }
        }
        throw new AssertionError("No " + type + " document in " + application);
    }

    // --- upload -------------------------------------------------------------------------

    @Test
    void uploadStoresPrivatelyAnalysesAndReturnsNodeShape() {
        String appId = newApplication(student);

        ResponseEntity<JsonNode> response = upload(appId, student, "id", ID_PDF, "My ID.pdf", "application/pdf");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("message").asText()).isEqualTo("Document uploaded successfully");
        JsonNode app = response.getBody().get("application");
        assertThat(app.get("_id").asText()).isEqualTo(appId);
        JsonNode doc = document(app, "id");
        assertThat(doc.get("name").asText()).isEqualTo("My ID.pdf");
        assertThat(doc.get("url").asText()).isEqualTo("/applications/" + appId + "/documents/id");
        assertThat(doc.get("contentType").asText()).isEqualTo("application/pdf");
        assertThat(doc.get("size").asLong()).isEqualTo(ID_PDF.length);
        assertThat(doc.get("uploadedAt").asText()).isNotBlank();
        JsonNode analysis = doc.get("analysis");
        assertThat(analysis.get("status").asText()).isEqualTo("completed");
        assertThat(analysis.get("document_type").asText()).isEqualTo("ID Card");
        assertThat(analysis.get("summary").asText()).isEqualTo("ID card of Asha Rao, Computer Engineering");
        assertThat(analysis.get("issues")).isEmpty();

        JsonNode ai = app.get("aiAnalysis");
        assertThat(ai.get("summary").asText()).isEqualTo("id: ID card of Asha Rao, Computer Engineering");
        assertThat(ai.get("document_type").asText()).isEqualTo("id: ID Card");
        assertThat(ai.get("issues")).isEmpty();

        // The OCR'd text went to the provider with the key; nothing else did.
        assertThat(stub.requests()).hasSize(1);
        assertThat(stub.requests().get(0).authorization()).isEqualTo("Bearer test-openrouter-key");
        assertThat(stub.requests().get(0).body()).contains("STUDENT IDENTITY CARD", "Asha Rao");

        // Stored privately under an opaque key that never appears in the response.
        String key = storageKey(appId, "id");
        assertThat(key).matches("[0-9a-f]{64}");
        assertThat(storedFiles()).containsExactly(key);
        assertThat(storageDir.resolve(key)).hasBinaryContent(ID_PDF);
        String body = response.getBody().toString();
        assertThat(body).doesNotContain(key).doesNotContain(storageDir.toString().replace("\\", "\\\\"))
                .doesNotContain("uploads/");
        assertThat(jdbc.queryForObject("select url from application_documents where application_id = ?",
                String.class, appId)).isNull();
    }

    @Test
    void onlyTheOwningStudentCanUpload() {
        String appId = newApplication(student);

        assertError(upload(appId, lab, "id", ID_PDF, "id.pdf", "application/pdf"), HttpStatus.FORBIDDEN,
                "Only students can upload documents");
        assertError(upload(appId, otherStudent, "id", ID_PDF, "id.pdf", "application/pdf"), HttpStatus.FORBIDDEN,
                "Not authorized");
        assertThat(upload(appId, null, "id", ID_PDF, "id.pdf", "application/pdf").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertError(upload(ObjectIdGenerator.generate(), student, "id", ID_PDF, "id.pdf", "application/pdf"),
                HttpStatus.NOT_FOUND, "Application not found");
        assertError(upload("not-an-id", student, "id", ID_PDF, "id.pdf", "application/pdf"),
                HttpStatus.BAD_REQUEST, "Invalid application id");

        assertThat(storedFiles()).isEmpty();
        assertThat(documentRows(appId)).isZero();
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void invalidFilesAreRefusedAndNothingIsKept() {
        String appId = newApplication(student);
        byte[] png = TestDocuments.png("STUDENT IDENTITY CARD");

        assertError(upload(appId, student, "passport", ID_PDF, "id.pdf", "application/pdf"), HttpStatus.BAD_REQUEST,
                "Invalid document type");
        assertError(upload(appId, student, null, ID_PDF, "id.pdf", "application/pdf"), HttpStatus.BAD_REQUEST,
                "Invalid document type");
        assertError(upload(appId, student, "id", null, null, null), HttpStatus.BAD_REQUEST, "No file uploaded");
        assertError(upload(appId, student, "id", new byte[0], "id.pdf", "application/pdf"), HttpStatus.BAD_REQUEST,
                "Uploaded file is empty");
        assertError(upload(appId, student, "id", "name,roll\nAsha,1".getBytes(), "id.pdf", "application/pdf"),
                HttpStatus.BAD_REQUEST, "Only PDF/JPEG/PNG files allowed");
        assertError(upload(appId, student, "id", "<html>".getBytes(), "id.html", "text/html"),
                HttpStatus.BAD_REQUEST, "Only PDF/JPEG/PNG files allowed");
        assertError(upload(appId, student, "id", png, "id.pdf", "application/pdf"), HttpStatus.BAD_REQUEST,
                "File content does not match its type");
        assertError(upload(appId, student, "id", TestDocuments.corruptPdf(), "id.pdf", "application/pdf"),
                HttpStatus.BAD_REQUEST, "File is corrupted or could not be read");
        assertError(upload(appId, student, "id", TestDocuments.corruptPng(), "id.png", "image/png"),
                HttpStatus.BAD_REQUEST, "File is corrupted or could not be read");
        assertError(upload(appId, student, "id", TestDocuments.passwordProtectedPdf(), "id.pdf", "application/pdf"),
                HttpStatus.BAD_REQUEST, "Password-protected PDFs are not supported");

        byte[] tooLarge = Arrays.copyOf(ID_PDF, 5 * 1024 * 1024 + 1);
        assertError(upload(appId, student, "id", tooLarge, "id.pdf", "application/pdf"), HttpStatus.BAD_REQUEST,
                "File too large");

        assertThat(storedFiles()).isEmpty();
        assertThat(documentRows(appId)).isZero();
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void sameTypeUploadReplacesTheDocumentAndDeletesTheOldFile() {
        String appId = newApplication(student);
        uploadPdf(appId, "id", ID_PDF);
        String firstKey = storageKey(appId, "id");

        byte[] newId = TestDocuments.textPdf("STUDENT IDENTITY CARD", "Name: Asha Rao (renewed)",
                "Roll number 2023800048, valid until 2027");
        ResponseEntity<JsonNode> response = upload(appId, student, "id", newId, "renewed-id.pdf", "application/pdf");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode app = response.getBody().get("application");
        assertThat(app.get("documents")).hasSize(1);
        assertThat(document(app, "id").get("name").asText()).isEqualTo("renewed-id.pdf");
        String secondKey = storageKey(appId, "id");
        assertThat(secondKey).isNotEqualTo(firstKey);
        assertThat(storedFiles()).containsExactly(secondKey);
        assertThat(storageDir.resolve(secondKey)).hasBinaryContent(newId);
        assertThat(documentRows(appId)).isEqualTo(1);
        assertThat(stub.requests()).hasSize(2);
    }

    @Test
    void documentsAreLockedAfterLabApprovalAndFinalDecisions() {
        String appId = newApplication(student);
        uploadAll(appId);
        assertThat(approve(appId, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
        Set<String> before = storedFiles();

        assertError(uploadPdf(appId, "id", ID_PDF), HttpStatus.BAD_REQUEST,
                "Documents cannot be changed after lab approval");
        assertThat(storedFiles()).isEqualTo(before);

        String rejected = newApplication(otherStudent);
        json(HttpMethod.PUT, "/applications/" + rejected + "/reject", lab);
        assertError(upload(rejected, otherStudent, "id", ID_PDF, "id.pdf", "application/pdf"),
                HttpStatus.BAD_REQUEST, "Cannot upload documents after application is finalized");
        assertThat(storedFiles()).isEqualTo(before);
    }

    // --- OCR and AI ---------------------------------------------------------------------

    @Test
    void documentsAreAnalysedIndependentlyAndAggregated() {
        String appId = newApplication(student);
        uploadPdf(appId, "lab", LAB_PDF);
        uploadPdf(appId, "id", ID_PDF);
        ResponseEntity<JsonNode> last = uploadPdf(appId, "library", LIBRARY_PDF);

        // One provider call per document, each with only that document's text.
        assertThat(stub.requests()).hasSize(3);
        assertThat(stub.requests().get(0).body()).contains("LABORATORY").doesNotContain("IDENTITY", "LIBRARY");
        assertThat(stub.requests().get(1).body()).contains("IDENTITY").doesNotContain("LABORATORY", "LIBRARY");
        assertThat(stub.requests().get(2).body()).contains("LIBRARY").doesNotContain("IDENTITY", "LABORATORY");

        JsonNode app = last.getBody().get("application");
        assertThat(document(app, "lab").get("analysis").get("issues").get(0).asText())
                .isEqualTo("Signature slightly faint");
        assertThat(document(app, "id").get("analysis").get("issues")).isEmpty();
        JsonNode ai = app.get("aiAnalysis");
        assertThat(ai.get("summary").asText()).isEqualTo("id: ID card of Asha Rao, Computer Engineering"
                + " | library: Library receipt for Asha Rao, all books returned | lab: Lab clearance for Asha Rao");
        assertThat(ai.get("document_type").asText())
                .isEqualTo("id: ID Card, library: Library Receipt, lab: Lab Clearance");
        assertThat(ai.get("issues")).hasSize(1);
        assertThat(ai.get("issues").get(0).asText()).isEqualTo("lab: Signature slightly faint");
        assertThat(jdbc.queryForList("select issue from application_ai_issues where application_id = ? "
                + "order by position", String.class, appId)).containsExactly("lab: Signature slightly faint");

        // Non-critical issues do not block the workflow.
        assertThat(approve(appId, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void criticalAiIssueStillAutoRejectsOnApproval() {
        stub.respond(body -> body.contains("LIBRARY")
                ? Reply.ok(analysis("Library Receipt", "Library receipt with pending dues", "Library dues outstanding"))
                : byDocumentText(body));
        String appId = newApplication(student);
        uploadAll(appId);

        ResponseEntity<JsonNode> response = approve(appId, lab);

        assertError(response, HttpStatus.BAD_REQUEST, "Application rejected due to critical document issues");
        JsonNode timeline = response.getBody().get("application").get("timeline");
        JsonNode last = timeline.get(timeline.size() - 1);
        assertThat(last.get("action").asText()).isEqualTo("auto-rejected");
        assertThat(last.get("comment").asText())
                .isEqualTo("AI detected critical issues: library: Library dues outstanding");
        assertThat(jdbc.queryForObject("select status from applications where id = ?", String.class, appId))
                .isEqualTo("rejected");
    }

    @Test
    void providerTimeoutBlocksApprovalUntilReanalysed() {
        String appId = newApplication(student);
        uploadPdf(appId, "id", ID_PDF);
        uploadPdf(appId, "library", LIBRARY_PDF);
        stub.respond(body -> new Reply(200, analysis("Lab Clearance", "late"), 3000));

        ResponseEntity<JsonNode> response = uploadPdf(appId, "lab", LAB_PDF);

        // The upload itself succeeds; the failure is recorded, never treated as "no issues".
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode lab1 = document(response.getBody().get("application"), "lab").get("analysis");
        assertThat(lab1.get("status").asText()).isEqualTo("failed");
        assertThat(lab1.get("error").asText()).isEqualTo("AI provider timed out");
        assertThat(response.getBody().get("application").get("aiAnalysis").get("summary").asText())
                .contains("lab: AI analysis unavailable (AI provider timed out)");

        assertError(approve(appId, lab), HttpStatus.BAD_REQUEST, "Document analysis is not complete: lab");
        assertThat(jdbc.queryForObject("select current_stage from applications where id = ?", String.class, appId))
                .isEqualTo("lab");

        // Provider back: re-run the analysis, then the approval goes through.
        stub.respond(DocumentIntegrationTest::byDocumentText);
        assertError(reanalyze(appId, "lab", hod), HttpStatus.FORBIDDEN, "Not authorized");
        assertError(reanalyze(appId, "lab", otherStudent), HttpStatus.FORBIDDEN, "Not authorized");
        ResponseEntity<JsonNode> retried = reanalyze(appId, "lab", lab);
        assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(retried.getBody().get("message").asText()).isEqualTo("Document analysed");
        assertThat(document(retried.getBody().get("application"), "lab").get("analysis").get("status").asText())
                .isEqualTo("completed");
        assertThat(approve(appId, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void malformedAndErrorAnswersAreFailuresNotCleanResults() {
        String appId = newApplication(student);
        stub.respond(body -> Reply.ok(OpenRouterStub.completion("Looks like a valid ID card to me!")));
        JsonNode analysis = document(uploadPdf(appId, "id", ID_PDF).getBody().get("application"), "id")
                .get("analysis");
        assertThat(analysis.get("status").asText()).isEqualTo("failed");
        assertThat(analysis.get("error").asText()).isEqualTo("AI provider returned a malformed response");
        assertThat(analysis.get("issues")).isEmpty();

        stub.respond(body -> new Reply(503, "{\"error\":{\"message\":\"down\"}}", 0));
        analysis = document(uploadPdf(appId, "library", LIBRARY_PDF).getBody().get("application"), "library")
                .get("analysis");
        assertThat(analysis.get("status").asText()).isEqualTo("failed");
        assertThat(analysis.get("error").asText()).isEqualTo("AI provider returned an error");

        stub.respond(DocumentIntegrationTest::byDocumentText);
        uploadPdf(appId, "lab", LAB_PDF);
        assertError(approve(appId, lab), HttpStatus.BAD_REQUEST, "Document analysis is not complete: id, library");
    }

    @Test
    void imagesAndScannedPdfsAreOcrdBeforeAnalysis() {
        String appId = newApplication(student);

        JsonNode idDoc = document(upload(appId, student, "id", TestDocuments.png("STUDENT IDENTITY CARD", "ASHA RAO"),
                "id.png", "image/png").getBody().get("application"), "id");
        assertThat(idDoc.get("contentType").asText()).isEqualTo("image/png");
        assertThat(idDoc.get("analysis").get("document_type").asText()).isEqualTo("ID Card");

        JsonNode libDoc = document(upload(appId, student, "library", TestDocuments.jpeg("LIBRARY RECEIPT", "ASHA RAO"),
                "library.jpg", "image/jpeg").getBody().get("application"), "library");
        assertThat(libDoc.get("contentType").asText()).isEqualTo("image/jpeg");
        assertThat(libDoc.get("analysis").get("document_type").asText()).isEqualTo("Library Receipt");

        JsonNode labDoc = document(uploadPdf(appId, "lab", TestDocuments.scannedPdf("LABORATORY CLEARANCE", "ASHA RAO"))
                .getBody().get("application"), "lab");
        assertThat(labDoc.get("analysis").get("document_type").asText()).isEqualTo("Lab Clearance");
        assertThat(stub.requests()).hasSize(3);
    }

    @Test
    void unreadableDocumentIsRecordedWithoutCallingTheAi() {
        String appId = newApplication(student);

        ResponseEntity<JsonNode> response = upload(appId, student, "id", TestDocuments.blankPng(), "blank.png",
                "image/png");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode analysis = document(response.getBody().get("application"), "id").get("analysis");
        assertThat(analysis.get("status").asText()).isEqualTo("unreadable");
        assertThat(analysis.get("summary").asText()).isEqualTo("No readable text");
        assertThat(response.getBody().get("application").get("aiAnalysis").get("issues").get(0).asText())
                .isEqualTo("id: Low OCR quality: no readable text found");
        assertThat(stub.requests()).isEmpty();

        // As in Node, low OCR quality is shown to reviewers but does not by itself block approval.
        uploadPdf(appId, "library", LIBRARY_PDF);
        uploadPdf(appId, "lab", LAB_PDF);
        assertThat(approve(appId, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // --- download -----------------------------------------------------------------------

    @Test
    void downloadRequiresOwnershipOrStageAccess() throws IOException {
        String appId = newApplication(student);
        uploadAll(appId);

        ResponseEntity<byte[]> own = download(appId, "id", student);
        assertThat(own.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(own.getBody()).isEqualTo(ID_PDF);
        assertThat(own.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(own.getHeaders().getContentDisposition().getType()).isEqualTo("inline");
        assertThat(own.getHeaders().getContentDisposition().getFilename()).isEqualTo("id-document.pdf");
        assertThat(own.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(own.getHeaders().getCacheControl()).contains("no-store");

        assertThat(download(appId, "library", lab).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<byte[]> otherStudentAttempt = download(appId, "id", otherStudent);
        assertThat(otherStudentAttempt.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(message(otherStudentAttempt)).isEqualTo("Not authorized");
        assertThat(download(appId, "id", hod).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(download(appId, "id", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Once the application reaches the HOD stage, the HOD may view it too.
        approve(appId, lab);
        assertThat(download(appId, "id", hod).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void downloadErrorsAreClean() throws IOException {
        String appId = newApplication(student);
        uploadPdf(appId, "id", ID_PDF);

        ResponseEntity<byte[]> badType = download(appId, "passport", student);
        assertThat(badType.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(message(badType)).isEqualTo("Invalid document type");
        ResponseEntity<byte[]> missing = download(appId, "lab", student);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(message(missing)).isEqualTo("Document not found");
        assertThat(download(ObjectIdGenerator.generate(), "id", student).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        Files.delete(storageDir.resolve(storageKey(appId, "id")));
        ResponseEntity<byte[]> gone = download(appId, "id", student);
        assertThat(gone.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(message(gone)).isEqualTo("Document file not found");
    }

    @Test
    void filesAreNotPubliclyServed() {
        String appId = newApplication(student);
        uploadPdf(appId, "id", ID_PDF);
        String key = storageKey(appId, "id");

        for (String path : List.of("/uploads/" + key, "/storage/documents/" + key, "/" + key, "/documents/" + key)) {
            assertThat(rest.exchange(path, HttpMethod.GET, new HttpEntity<>(auth(null)), byte[].class)
                    .getStatusCode().is2xxSuccessful()).as(path).isFalse();
            assertThat(rest.exchange(path, HttpMethod.GET, new HttpEntity<>(auth(student)), byte[].class)
                    .getStatusCode().is2xxSuccessful()).as(path).isFalse();
        }
    }

    // --- failure handling ---------------------------------------------------------------

    @Test
    void uploadThatCannotBeSavedLeavesNoFileBehind() throws Exception {
        String appId = newApplication(student);
        stub.respond(body -> new Reply(200, analysis("ID Card", "slow"), 800));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ResponseEntity<JsonNode>> pending = pool.submit(() -> uploadPdf(appId, "id", ID_PDF));
            // While the document is being analysed, the lab rejects the application.
            assertThat(stub.received().await(20, TimeUnit.SECONDS)).isTrue();
            assertThat(json(HttpMethod.PUT, "/applications/" + appId + "/reject", lab).getStatusCode())
                    .isEqualTo(HttpStatus.OK);

            assertError(pending.get(30, TimeUnit.SECONDS), HttpStatus.BAD_REQUEST,
                    "Cannot upload documents after application is finalized");
        } finally {
            pool.shutdownNow();
        }
        assertThat(storedFiles()).isEmpty();
        assertThat(documentRows(appId)).isZero();
        assertThat(jdbc.queryForObject("select status from applications where id = ?", String.class, appId))
                .isEqualTo("rejected");
    }

    @Test
    void orphanSweepDeletesOnlyOldUnreferencedFiles() throws IOException {
        String appId = newApplication(student);
        uploadPdf(appId, "id", ID_PDF);
        String referenced = storageKey(appId, "id");
        String oldOrphan = storage.store(new java.io.ByteArrayInputStream("orphan".getBytes()));
        String recentOrphan = storage.store(new java.io.ByteArrayInputStream("in flight".getBytes()));
        FileTime longAgo = FileTime.from(Instant.now().minus(7, ChronoUnit.HOURS));
        Files.setLastModifiedTime(storageDir.resolve(referenced), longAgo);
        Files.setLastModifiedTime(storageDir.resolve(oldOrphan), longAgo);

        assertThat(sweeper.sweep()).isEqualTo(1);

        assertThat(storedFiles()).containsExactlyInAnyOrder(referenced, recentOrphan);
        assertThat(download(appId, "id", student).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void responsesKeepTheExistingApplicationContract() {
        String appId = newApplication(student);
        uploadAll(appId);

        JsonNode listed = json(HttpMethod.GET, "/applications", student).getBody().get(0);
        assertThat(listed.get("_id").asText()).isEqualTo(appId);
        assertThat(listed.get("studentId").get("_id").asText()).isEqualTo(student.id());
        assertThat(listed.get("createdAt").asText()).isNotBlank();
        assertThat(listed.get("documents")).hasSize(3).allSatisfy(d -> {
            assertThat(d.has("type")).isTrue();
            assertThat(d.has("name")).isTrue();
            assertThat(d.get("url").asText()).startsWith("/applications/" + appId + "/documents/");
        });
        assertThat(listed.get("documents")).extracting(d -> d.get("type").asText())
                .containsExactly("id", "library", "lab");
        assertThat(listed.get("aiAnalysis").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("summary", "document_type", "issues");
        Map<String, Object> row = jdbc.queryForMap("select status, current_stage from applications where id = ?", appId);
        assertThat(row).containsEntry("status", "pending").containsEntry("current_stage", "lab");
    }
}
