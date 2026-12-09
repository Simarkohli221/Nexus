package com.nexus.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.OpenRouterStub;
import com.nexus.support.OpenRouterStub.Reply;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.support.RazorpayStub;
import com.nexus.support.SmtpStub;
import com.nexus.support.TestDocuments;
import com.nexus.user.Role;
import com.nexus.user.provisioning.StaffProvisioningService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * The whole clearance lifecycle as the React app drives it, end to end over HTTP against
 * PostgreSQL: public registration and login for students, provisioned staff logging in,
 * real uploads through real OCR (Tesseract and PDFBox), lab / HOD / principal approval,
 * Razorpay payment of dues, the certificate with its QR code, public verification, the
 * ZIP locker, notification emails, rejection with resubmission, and the authorization
 * boundaries between the four roles. Only external services are replaced: Razorpay
 * ({@link RazorpayStub}), SMTP ({@link SmtpStub}) and the AI provider ({@link OpenRouterStub}).
 */
@PostgresIntegrationTest
class ClearanceLifecycleE2ETest extends ApiTestSupport {

    private static final String VERIFY_BASE = "https://nexus.example.test/verify/";
    private static final String PASSWORD = "Clearance-Pass-2026";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final String FROM = "nexus-e2e@example.test";

    private static final OpenRouterStub AI = new OpenRouterStub();
    private static final RazorpayStub RAZORPAY = new RazorpayStub();
    private static final SmtpStub SMTP = new SmtpStub();
    private static final Path STORAGE = tempDir();

    @DynamicPropertySource
    static void externalServices(DynamicPropertyRegistry registry) {
        registry.add("nexus.ai.openrouter.base-url", AI::baseUrl);
        registry.add("nexus.ai.openrouter.api-key", () -> "test-openrouter-key");
        registry.add("nexus.documents.storage-dir", STORAGE::toString);
        registry.add("nexus.payments.razorpay.base-url", RAZORPAY::baseUrl);
        registry.add("nexus.payments.razorpay.key-id", () -> RazorpayStub.KEY_ID);
        registry.add("nexus.payments.razorpay.key-secret", () -> RazorpayStub.KEY_SECRET);
        registry.add("nexus.payments.mock-enabled", () -> "false");
        registry.add("spring.mail.host", () -> "127.0.0.1");
        registry.add("spring.mail.port", SMTP::port);
        registry.add("spring.mail.properties.mail.smtp.starttls.enable", () -> "false");
        registry.add("spring.mail.properties.mail.smtp.auth", () -> "false");
        registry.add("nexus.notifications.enabled", () -> "true");
        registry.add("nexus.notifications.from", () -> FROM);
    }

    @AfterAll
    static void stopStubs() {
        AI.close();
        RAZORPAY.close();
        SMTP.close();
    }

    @Autowired
    private StaffProvisioningService staffProvisioning;

    /** A user as the React app holds it after login: id, role and bearer token. */
    record Session(String id, String email, String role, String token) {
    }

    private Session lab;
    private Session hod;
    private Session principal;

    @BeforeEach
    void setUp() {
        AI.reset();
        AI.respond(ClearanceLifecycleE2ETest::analyse);
        RAZORPAY.reset();
        SMTP.reset();
        lab = staff(Role.LAB, "Lab In-charge");
        hod = staff(Role.HOD, "Head of Department");
        principal = staff(Role.PRINCIPAL, "Principal");
    }

    /** The AI's verdict depends on the OCR text it receives, so the real OCR output is checked. */
    static Reply analyse(String requestBody) {
        if (requestBody.contains("FINE")) {
            return Reply.ok(OpenRouterStub.analysis("Library Receipt", "Receipt shows an unpaid fine",
                    "Library fine of Rs 200 outstanding"));
        }
        if (requestBody.contains("IDENTITY")) {
            return Reply.ok(OpenRouterStub.analysis("ID Card", "Identity card of the student"));
        }
        if (requestBody.contains("LIBRARY")) {
            return Reply.ok(OpenRouterStub.analysis("Library Receipt", "All books returned"));
        }
        if (requestBody.contains("LABORATORY")) {
            return Reply.ok(OpenRouterStub.analysis("Lab Clearance", "Equipment returned"));
        }
        return Reply.ok(OpenRouterStub.analysis("Unknown", "Unrecognised document", "Document unreadable"));
    }

    // --- the full lifecycle ---------------------------------------------------------------

    @Test
    void studentIsClearedFromRegistrationToVerifiedCertificate() throws Exception {
        Session student = registerAndLogin("Asha Rao", "asha");
        assertThat(student.role()).isEqualTo("student");
        assertThat(mailTo(student.email(), "Welcome to")).isNotNull();

        // Create the application and upload the three documents through real OCR:
        // an image (Tesseract), a scanned PDF (rendered + Tesseract) and a text PDF (PDFBox).
        String id = createApplication(student);
        assertThat(mailTo(student.email(), "Application submitted")).isNotNull();
        JsonNode afterId = upload(student, id, "id", TestDocuments.png("STUDENT IDENTITY CARD", "ASHA RAO"),
                "id-card.png", "image/png");
        upload(student, id, "library", TestDocuments.scannedPdf("LIBRARY RECEIPT", "ALL BOOKS RETURNED"),
                "library.pdf", "application/pdf");
        JsonNode application = upload(student, id, "lab",
                TestDocuments.textPdf("LABORATORY CLEARANCE", "Equipment returned"), "lab.pdf", "application/pdf");

        assertThat(afterId.get("documents").get(0).get("analysis").get("status").asText()).isEqualTo("completed");
        for (JsonNode document : application.get("documents")) {
            assertThat(document.get("analysis").get("status").asText()).as(document.get("type").asText())
                    .isEqualTo("completed");
            assertThat(document.get("url").asText()).startsWith("/applications/" + id + "/documents/")
                    .doesNotContain("uploads");
        }
        assertThat(application.get("aiAnalysis").get("summary").asText())
                .contains("Identity card", "All books returned", "Equipment returned");
        assertThat(AI.requests()).hasSize(3);

        // Uploaded documents download with the token, for the owner and the reviewer.
        assertThat(get(student, "/applications/" + id + "/documents/lab", byte[].class).getBody())
                .startsWith("%PDF-".getBytes(StandardCharsets.US_ASCII));
        assertThat(get(lab, "/applications/" + id + "/documents/id", byte[].class).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // The lab sets dues; approval is blocked until the student pays them.
        assertThat(json(HttpMethod.POST, "/dues", lab,
                Map.of("studentId", student.id(), "libraryDue", "120.50", "labDue", "80", "feesDue", "0"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(queue(lab)).contains(id);
        ResponseEntity<JsonNode> blocked = json(HttpMethod.PUT, "/applications/" + id + "/approve", lab,
                Map.of("comment", "ok"));
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(blocked.getBody().get("message").asText()).isEqualTo("Clear pending dues before approval");

        payDues(student, 20050);
        JsonNode dues = json(HttpMethod.GET, "/dues/" + student.id(), student, null).getBody();
        assertThat(dues.get("status").asText()).isEqualTo("cleared");
        assertThat(dues.get("libraryDue").decimalValue()).isZero();

        // Lab -> HOD -> principal, each queue showing the application only at its stage.
        approve(lab, id, "Lab equipment returned");
        assertThat(queue(lab)).doesNotContain(id);
        assertThat(queue(hod)).contains(id);
        assertThat(mailTo(student.email(), "Application approved by")).isNotNull();
        approve(hod, id, "No departmental dues");
        assertThat(queue(principal)).contains(id);
        JsonNode cleared = approve(principal, id, "Cleared");
        assertThat(cleared.get("status").asText()).isEqualTo("approved");
        assertThat(cleared.get("currentStage").asText()).isEqualTo("completed");
        assertThat(timelineActions(cleared)).containsExactly("student:created", "lab:approved", "hod:approved",
                "principal:approved");
        assertThat(mailTo(student.email(), "No Dues clearance approved")).isNotNull();

        // Certificate with a QR code that leads to the public verification.
        ResponseEntity<byte[]> certificate = get(student, "/certificate/" + id, byte[].class);
        assertThat(certificate.getStatusCode()).isEqualTo(HttpStatus.OK);
        String qr;
        try (PDDocument pdf = Loader.loadPDF(certificate.getBody())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("NO DUES CERTIFICATE", "Asha Rao", id);
            qr = decodeQr(pdf.getPage(0));
        }
        assertThat(qr).isEqualTo(VERIFY_BASE + id);
        ResponseEntity<JsonNode> verification = json(HttpMethod.GET, "/verify/" + qr.substring(VERIFY_BASE.length()),
                null, null);
        assertThat(verification.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verification.getBody().get("valid").asBoolean()).isTrue();
        assertThat(verification.getBody().get("status").asText()).isEqualTo("approved");

        // ZIP locker: the three documents and the certificate.
        ResponseEntity<byte[]> zip = get(student, "/zip/" + id, byte[].class);
        assertThat(zip.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, byte[]> entries = unzip(zip.getBody());
        assertThat(entries).hasSize(4);
        assertThat(entries.keySet()).anyMatch(n -> n.startsWith("id"))
                .anyMatch(n -> n.startsWith("library")).anyMatch(n -> n.startsWith("lab"))
                .anyMatch(n -> n.toLowerCase().contains("certificate"));

        // The finished application can no longer be changed.
        assertThat(rawUpload(student, id, "id", TestDocuments.textPdf("IDENTITY"), "x.pdf", "application/pdf")
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(json(HttpMethod.PUT, "/applications/" + id + "/reject", principal, Map.of("reason", "late"))
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // --- rejection and resubmission --------------------------------------------------------

    @Test
    void rejectedStudentResubmitsAndIsCleared() throws Exception {
        Session student = registerAndLogin("Vikram Nair", "vikram");
        String first = createApplication(student);
        uploadAll(student, first);
        approve(lab, first, "ok");

        ResponseEntity<JsonNode> rejected = json(HttpMethod.PUT, "/applications/" + first + "/reject", hod,
                Map.of("reason", "Project report not submitted"));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = rejected.getBody().get("application");
        assertThat(body.get("status").asText()).isEqualTo("rejected");
        assertThat(body.get("currentStage").asText()).isEqualTo("hod");
        JsonNode last = body.get("timeline").get(body.get("timeline").size() - 1);
        assertThat(last.get("role").asText()).isEqualTo("hod");
        assertThat(last.get("action").asText()).isEqualTo("rejected");
        assertThat(last.get("comment").asText()).isEqualTo("Project report not submitted");
        assertThat(mailTo(student.email(), "Application rejected").body()).contains("Project report not submitted");
        assertThat(queue(hod)).doesNotContain(first);

        // A rejected application is final; the student starts a new one.
        assertThat(rawUpload(student, first, "id", TestDocuments.textPdf("STUDENT IDENTITY CARD"), "id.pdf",
                "application/pdf").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        String second = createApplication(student);
        assertThat(second).isNotEqualTo(first);
        // Only one active application at a time.
        assertThat(json(HttpMethod.POST, "/applications", student, null).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        uploadAll(student, second);
        approve(lab, second, "ok");
        approve(hod, second, "Report received");
        approve(principal, second, "Cleared");

        JsonNode mine = json(HttpMethod.GET, "/applications", student, null).getBody();
        assertThat(mine).hasSize(2);
        assertThat(mine.get(0).get("_id").asText()).isEqualTo(second);
        assertThat(mine.get(0).get("status").asText()).isEqualTo("approved");
        assertThat(mine.get(1).get("status").asText()).isEqualTo("rejected");
        assertThat(get(student, "/certificate/" + second, byte[].class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(student, "/certificate/" + first, byte[].class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(json(HttpMethod.GET, "/verify/" + first, null, null).getBody().get("valid").asBoolean()).isFalse();
    }

    @Test
    void criticalAiFindingRejectsAutomaticallyAndTheStudentResubmits() throws Exception {
        Session student = registerAndLogin("Kabir Singh", "kabir");
        String first = createApplication(student);
        uploadAll(student, first);
        // The library receipt is replaced by one showing an unpaid fine: a critical AI finding.
        JsonNode replaced = upload(student, first, "library", TestDocuments.textPdf("LIBRARY NOTICE", "UNPAID FINE"),
                "notice.pdf", "application/pdf");
        assertThat(replaced.get("aiAnalysis").get("issues").toString()).contains("Library fine of Rs 200 outstanding");

        ResponseEntity<JsonNode> outcome = json(HttpMethod.PUT, "/applications/" + first + "/approve", lab,
                Map.of("comment", "checking"));
        assertThat(outcome.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(outcome.getBody().get("message").asText())
                .isEqualTo("Application rejected due to critical document issues");
        assertThat(outcome.getBody().get("application").get("status").asText()).isEqualTo("rejected");

        String second = createApplication(student);
        uploadAll(student, second);
        assertThat(approve(lab, second, "ok").get("currentStage").asText()).isEqualTo("hod");
    }

    // --- authorization boundaries ------------------------------------------------------------

    @Test
    void eachRoleIsConfinedToItsOwnWork() throws Exception {
        Session student = registerAndLogin("Meera Iyer", "meera");
        Session other = registerAndLogin("Rohan Gupta", "rohan");
        String id = createApplication(student);
        uploadAll(student, id);

        // Without a token, or with a forged one.
        assertThat(json(HttpMethod.GET, "/applications", null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(json(HttpMethod.GET, "/applications", new Session("x", "x", "student", "forged.token.value"), null)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get(null, "/applications/" + id + "/documents/id", byte[].class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // Public registration never creates staff, whatever the body says.
        ResponseEntity<JsonNode> sneaky = json(HttpMethod.POST, "/auth/register", null,
                Map.of("name", "Sneaky", "email", unique("sneaky"), "password", PASSWORD, "role", "principal"));
        assertThat(sneaky.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        track(sneaky.getBody().get("user").get("_id").asText());
        assertThat(sneaky.getBody().get("user").get("role").asText()).isEqualTo("student");

        // Students: no approvals, no other students' data, no staff tools.
        assertThat(status(HttpMethod.PUT, "/applications/" + id + "/approve", student)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status(HttpMethod.PUT, "/applications/" + id + "/reject", student)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json(HttpMethod.GET, "/applications", other, null).getBody()).isEmpty();
        assertThat(get(other, "/applications/" + id + "/documents/id", byte[].class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get(other, "/zip/" + id, byte[].class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json(HttpMethod.GET, "/dues/" + student.id(), other, null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json(HttpMethod.POST, "/dues", student, Map.of("studentId", student.id(), "libraryDue", "0"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(rawUpload(other, id, "id", TestDocuments.textPdf("STUDENT IDENTITY CARD"), "id.pdf",
                "application/pdf").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Staff: no applications or payments of their own, and only their own stage.
        assertThat(status(HttpMethod.POST, "/applications", lab)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status(HttpMethod.POST, "/payment/create-order", hod)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status(HttpMethod.PUT, "/applications/" + id + "/approve", hod)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status(HttpMethod.PUT, "/applications/" + id + "/approve", principal)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(queue(hod)).doesNotContain(id);
        // Reviewers of later stages cannot open documents before the application reaches them.
        assertThat(get(hod, "/applications/" + id + "/documents/id", byte[].class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        approve(lab, id, "ok");
        assertThat(get(hod, "/applications/" + id + "/documents/id", byte[].class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(status(HttpMethod.PUT, "/applications/" + id + "/approve", lab)).isEqualTo(HttpStatus.FORBIDDEN);

        // The certificate exists only after final approval.
        assertThat(get(student, "/certificate/" + id, byte[].class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        approve(hod, id, "ok");
        approve(principal, id, "ok");
        assertThat(get(other, "/certificate/" + id, byte[].class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get(student, "/certificate/" + id, byte[].class).getStatusCode()).isEqualTo(HttpStatus.OK);
        // Verification is public but reveals only masked details.
        JsonNode verified = json(HttpMethod.GET, "/verify/" + id, null, null).getBody();
        assertThat(verified.toString()).doesNotContain(student.email());
    }

    // --- helpers: the calls the React app makes ---------------------------------------------

    private Session registerAndLogin(String name, String handle) {
        String email = unique(handle);
        ResponseEntity<JsonNode> registered = json(HttpMethod.POST, "/auth/register", null,
                Map.of("name", name, "email", email, "password", PASSWORD));
        assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        track(registered.getBody().get("user").get("_id").asText());
        return login(email);
    }

    private Session staff(Role role, String name) {
        String email = unique(role.value());
        track(staffProvisioning.provision(name, email, role, PASSWORD.toCharArray()).getId());
        Session session = login(email);
        assertThat(session.role()).isEqualTo(role.value());
        return session;
    }

    private Session login(String email) {
        ResponseEntity<JsonNode> response = json(HttpMethod.POST, "/auth/login", null,
                Map.of("email", email.toUpperCase(), "password", PASSWORD));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        JsonNode user = body.get("user");
        Session session = new Session(user.get("_id").asText(), user.get("email").asText(), user.get("role").asText(),
                body.get("token").asText());
        JsonNode me = json(HttpMethod.GET, "/auth/me", session, null).getBody();
        assertThat(me.get("user").get("_id").asText()).isEqualTo(session.id());
        return session;
    }

    private static String unique(String handle) {
        return handle + "." + UUID.randomUUID().toString().substring(0, 8) + "@college.edu";
    }

    private String createApplication(Session student) {
        ResponseEntity<JsonNode> response = json(HttpMethod.POST, "/applications", student, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("application").get("_id").asText();
    }

    private void uploadAll(Session student, String id) {
        upload(student, id, "id", TestDocuments.textPdf("STUDENT IDENTITY CARD"), "id.pdf", "application/pdf");
        upload(student, id, "library", TestDocuments.textPdf("LIBRARY RECEIPT"), "library.pdf", "application/pdf");
        upload(student, id, "lab", TestDocuments.textPdf("LABORATORY CLEARANCE"), "lab.pdf", "application/pdf");
    }

    private JsonNode upload(Session student, String id, String type, byte[] content, String filename,
                            String contentType) {
        ResponseEntity<JsonNode> response = rawUpload(student, id, type, content, filename, contentType);
        assertThat(response.getStatusCode()).as("upload of %s", type).isEqualTo(HttpStatus.OK);
        return response.getBody().get("application");
    }

    private ResponseEntity<JsonNode> rawUpload(Session student, String id, String type, byte[] content,
                                               String filename, String contentType) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("type", type);
        HttpHeaders part = new HttpHeaders();
        part.setContentType(MediaType.parseMediaType(contentType));
        body.add("document", new HttpEntity<>(new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename;
            }
        }, part));
        HttpHeaders headers = auth(student);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return rest.exchange("/applications/" + id + "/upload", HttpMethod.POST, new HttpEntity<>(body, headers),
                JsonNode.class);
    }

    private JsonNode approve(Session reviewer, String id, String comment) {
        ResponseEntity<JsonNode> response = json(HttpMethod.PUT, "/applications/" + id + "/approve", reviewer,
                Map.of("comment", comment));
        assertThat(response.getStatusCode()).as("approval by %s", reviewer.role()).isEqualTo(HttpStatus.OK);
        return response.getBody().get("application");
    }

    private List<String> queue(Session reviewer) {
        List<String> ids = new ArrayList<>();
        json(HttpMethod.GET, "/applications", reviewer, null).getBody().forEach(a -> ids.add(a.get("_id").asText()));
        return ids;
    }

    /** The Razorpay checkout as the browser runs it: order, payment at Razorpay, signed verification. */
    private void payDues(Session student, long expectedPaise) {
        ResponseEntity<JsonNode> created = json(HttpMethod.POST, "/payment/create-order", student, null);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody().get("key").asText()).isEqualTo(RazorpayStub.KEY_ID);
        JsonNode order = created.getBody().get("order");
        assertThat(order.get("amount").asLong()).isEqualTo(expectedPaise);
        String orderId = order.get("id").asText();
        String paymentId = RAZORPAY.addPayment(orderId, expectedPaise, "INR", "captured");
        Map<String, Object> checkout = new HashMap<>();
        checkout.put("razorpay_order_id", orderId);
        checkout.put("razorpay_payment_id", paymentId);
        checkout.put("razorpay_signature", RazorpayStub.signature(orderId, paymentId));
        ResponseEntity<JsonNode> verified = json(HttpMethod.POST, "/payment/verify", student, checkout);
        assertThat(verified.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verified.getBody().get("payment").get("status").asText()).isEqualTo("paid");
    }

    private static List<String> timelineActions(JsonNode application) {
        List<String> actions = new ArrayList<>();
        application.get("timeline").forEach(t -> actions.add(t.get("role").asText() + ":" + t.get("action").asText()));
        return actions;
    }

    private SmtpStub.Message mailTo(String email, String subjectPrefix) {
        return SMTP.await(m -> m.recipients().contains(email) && m.subject().startsWith(subjectPrefix), WAIT);
    }

    private HttpStatus status(HttpMethod method, String path, Session session) {
        return HttpStatus.valueOf(json(method, path, session, null).getStatusCode().value());
    }

    private ResponseEntity<JsonNode> json(HttpMethod method, String path, Session session, Object body) {
        HttpHeaders headers = auth(session);
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private <T> ResponseEntity<T> get(Session session, String path, Class<T> type) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(auth(session)), type);
    }

    private static HttpHeaders auth(Session session) {
        HttpHeaders headers = new HttpHeaders();
        if (session != null) {
            headers.setBearerAuth(session.token());
        }
        return headers;
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private static String decodeQr(PDPage page) throws Exception {
        List<BufferedImage> images = new ArrayList<>();
        for (COSName name : page.getResources().getXObjectNames()) {
            PDXObject object = page.getResources().getXObject(name);
            if (object instanceof PDImageXObject image) {
                images.add(image.getImage());
            }
        }
        assertThat(images).hasSize(1);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(images.get(0))));
        return new QRCodeReader().decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("nexus-e2e-storage");
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
