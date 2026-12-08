package com.nexus.certificate;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.Result;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Certificates for applications approved through the real workflow, and the public QR
 * verification, over HTTP against PostgreSQL. The PDF is parsed with PDFBox and its QR code
 * decoded with ZXing.
 */
@PostgresIntegrationTest
class CertificateIntegrationTest extends ApiTestSupport {

    private static final String VERIFY_BASE = "https://nexus.example.test/verify/";

    private Actor student;
    private Actor otherStudent;
    private Actor lab;
    private Actor hod;
    private Actor principal;

    @BeforeEach
    void setUp() {
        student = actor("Asha Rao Kumar", Role.STUDENT);
        otherStudent = actor("Ravi Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
        hod = actor("Hod", Role.HOD);
        principal = actor("Principal", Role.PRINCIPAL);
    }

    private ResponseEntity<byte[]> download(String id, Actor actor) {
        HttpHeaders headers = new HttpHeaders();
        if (actor != null) {
            headers.setBearerAuth(actor.token());
        }
        return rest.exchange("/certificate/" + id, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
    }

    private ResponseEntity<JsonNode> downloadError(String id, Actor actor) {
        return call(HttpMethod.GET, "/certificate/" + id, actor, null);
    }

    private ResponseEntity<JsonNode> verify(String id) {
        return call(HttpMethod.GET, "/verify/" + id, null, null);
    }

    @Test
    void approvedApplicationYieldsACertificateWithAWorkingQrCode() throws Exception {
        String id = approvedApplication(student, lab, hod, principal);

        ResponseEntity<byte[]> response = download(id, student);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(response.getHeaders().getContentDisposition().getType()).isEqualTo("attachment");
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("certificate_" + id + ".pdf");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");

        String qrText;
        try (PDDocument pdf = Loader.loadPDF(response.getBody())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(1);
            String text = new PDFTextStripper().getText(pdf);
            assertThat(text).contains("Nexus Test Institute", "NO DUES CERTIFICATE", "Asha Rao Kumar",
                    student.email(), id, "CLEARED", "Approved on", "Laboratory", "Head of Department", "Principal",
                    "Scan to verify certificate", "Authorized Signature");
            // The printed link may wrap across lines.
            assertThat(text.replaceAll("\\s+", "")).contains(VERIFY_BASE + id);
            qrText = decodeQr(pdf.getPage(0));
        }
        assertThat(qrText).isEqualTo(VERIFY_BASE + id);

        // Following the QR code: the public check confirms it with masked personal data.
        String scannedId = qrText.substring(VERIFY_BASE.length());
        ResponseEntity<JsonNode> verification = verify(scannedId);
        assertThat(verification.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = verification.getBody();
        assertThat(body.get("valid").asBoolean()).isTrue();
        assertThat(body.get("applicationId").asText()).isEqualTo(id);
        assertThat(body.get("status").asText()).isEqualTo("approved");
        assertThat(body.get("studentName").asText()).isEqualTo("Asha K.");
        assertThat(body.get("email").asText()).isEqualTo("st***@college.edu");
        assertThat(body.get("issuedBy").asText()).isEqualTo("Nexus Test Institute");
        assertThat(body.get("approvedAt").asText()).isNotBlank();
        String raw = body.toString();
        assertThat(raw).doesNotContain(student.email(), "Rao", student.id());
    }

    @Test
    void ownerAndStaffMayDownloadButNotOtherStudents() {
        String id = approvedApplication(student, lab, hod, principal);

        assertThat(download(id, hod).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(download(id, principal).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(download(id.toUpperCase(), student).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertError(downloadError(id, otherStudent), HttpStatus.FORBIDDEN, "Not authorized to access this certificate");
        assertThat(downloadError(id, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void noCertificateBeforeFinalApproval() {
        String id = pendingApplication(student);
        assertError(downloadError(id, student), HttpStatus.BAD_REQUEST,
                "Certificate can only be generated after final approval");

        // Two of three approvals: still not final.
        call(HttpMethod.PUT, "/applications/" + id + "/approve", lab, null);
        call(HttpMethod.PUT, "/applications/" + id + "/approve", hod, null);
        assertError(downloadError(id, student), HttpStatus.BAD_REQUEST,
                "Certificate can only be generated after final approval");

        ResponseEntity<JsonNode> verification = verify(id);
        assertError(verification, HttpStatus.BAD_REQUEST, "Certificate not valid");
        assertThat(verification.getBody().get("valid").asBoolean()).isFalse();
    }

    @Test
    void rejectedApplicationsHaveNoValidCertificate() {
        String id = pendingApplication(student);
        call(HttpMethod.PUT, "/applications/" + id + "/reject", lab, Map.of("reason", "Lab equipment missing"));

        assertError(downloadError(id, student), HttpStatus.BAD_REQUEST,
                "Certificate can only be generated after final approval");
        assertThat(verify(id).getBody().get("valid").asBoolean()).isFalse();
    }

    @Test
    void unknownOrMalformedIds() {
        String unknown = ObjectIdGenerator.generate();
        assertError(downloadError(unknown, student), HttpStatus.NOT_FOUND, "Application not found");
        assertError(downloadError("not-an-id", student), HttpStatus.BAD_REQUEST, "Invalid application id");

        for (String id : List.of(unknown, "not-an-id")) {
            ResponseEntity<JsonNode> response = verify(id);
            assertError(response, HttpStatus.NOT_FOUND, "Certificate not found");
            assertThat(response.getBody().get("valid").asBoolean()).isFalse();
        }
    }

    /** Decodes the QR code image embedded in the page. */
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
        Result result = new QRCodeReader().decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE));
        return result.getText();
    }
}
