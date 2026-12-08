package com.nexus.dues;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/** {@code POST /api/csv/upload} over real HTTP (multipart) against PostgreSQL. */
@PostgresIntegrationTest
class CsvImportIntegrationTest extends ApiTestSupport {

    private Actor lab;
    private Actor hod;
    private Actor asha;
    private Actor ravi;
    private Actor meera;

    @BeforeEach
    void setUp() {
        lab = actor("Lab One", Role.LAB);
        hod = actor("Hod", Role.HOD);
        asha = actor("Asha Student", Role.STUDENT);
        ravi = actor("Ravi Student", Role.STUDENT);
        meera = actor("Meera Student", Role.STUDENT);
    }

    private ResponseEntity<JsonNode> upload(Actor actor, byte[] content) {
        HttpHeaders headers = new HttpHeaders();
        if (actor != null) {
            headers.setBearerAuth(actor.token());
        }
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        if (content != null) {
            form.add("file", new ByteArrayResource(content) {
                @Override
                public String getFilename() {
                    return "dues.csv";
                }
            });
        } else {
            form.add("note", "no file part");
        }
        return rest.exchange("/csv/upload", HttpMethod.POST, new HttpEntity<>(form, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> upload(Actor actor, String csv) {
        return upload(actor, csv.getBytes(StandardCharsets.UTF_8));
    }

    private Map<String, Object> dues(Actor student) {
        return jdbc.queryForMap("select library_due, lab_due, fees_due, status from dues where student_id = ?",
                student.id());
    }

    private int duesCount(Actor... students) {
        int count = 0;
        for (Actor s : students) {
            count += jdbc.queryForObject("select count(*) from dues where student_id = ?", Integer.class, s.id());
        }
        return count;
    }

    private void existingDues(Actor student, String library, String lab, String fees) {
        ResponseEntity<JsonNode> response = call(HttpMethod.POST, "/dues", this.lab,
                Map.of("studentId", student.id(), "libraryDue", library, "labDue", lab, "feesDue", fees));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void importsByIdAndEmailAndReportsCreatedUpdatedUnchanged() {
        existingDues(ravi, "5", "5", "5");
        existingDues(meera, "1.50", "0", "0");
        // BOM, header case/spacing variants, an extra column, CRLF line ends and a blank line.
        String csv = "\uFEFFName,Student ID,EMAIL,library_due,LabDue,feesDue\r\n"
                + "Asha," + asha.id() + ",,100,0,50.25\r\n"
                + "\r\n"
                + "Ravi,," + ravi.email().toUpperCase() + ",0,0,0\r\n"
                + "Meera," + meera.id() + ",,1.5,0,0\r\n";

        ResponseEntity<JsonNode> response = upload(lab, csv);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.get("message").asText()).isEqualTo("CSV uploaded and dues updated");
        assertThat(body.get("count").asInt()).isEqualTo(3);
        assertThat(body.get("created").asInt()).isEqualTo(1);
        assertThat(body.get("updated").asInt()).isEqualTo(1);
        assertThat(body.get("unchanged").asInt()).isEqualTo(1);

        Map<String, Object> ashaDues = dues(asha);
        assertThat((BigDecimal) ashaDues.get("library_due")).isEqualByComparingTo("100");
        assertThat((BigDecimal) ashaDues.get("fees_due")).isEqualByComparingTo("50.25");
        assertThat(ashaDues.get("status")).isEqualTo("pending");
        assertThat(dues(ravi).get("status")).isEqualTo("cleared");
        assertThat((BigDecimal) dues(meera).get("library_due")).isEqualByComparingTo("1.50");
    }

    @Test
    void anyInvalidRowRejectsTheWholeFileWithRowNumbers() {
        existingDues(ravi, "5", "5", "5");
        String unknownId = ObjectIdGenerator.generate();
        String csv = "studentId,email,libraryDue,labDue,feesDue\n"
                + ravi.id() + ",,0,0,0\n"                          // row 2: valid
                + asha.id() + ",,-5,abc,\n"                        // row 3: three problems
                + unknownId + ",,1,1,1\n"                          // row 4: unknown student
                + ",nobody@college.edu,1,1,1\n"                    // row 5: unknown email
                + hod.id() + ",,1,1,1\n"                           // row 6: staff account
                + "xyz,,1,1,1\n"                                   // row 7: malformed id
                + ",,1,1,1\n"                                      // row 8: no identifier
                + meera.id() + ",,1.001,1e3,1\n"                   // row 9: bad precision/notation
                + ",ravi-not-an-email,1,1,1\n"                     // row 10: bad email
                + ",," + "\n"                                      // blank row (ignored)
                + "," + ravi.email() + ",2,2,2\n";                 // row 12: duplicate of row 2

        ResponseEntity<JsonNode> response = upload(lab, csv);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode body = response.getBody();
        assertThat(body.get("message").asText()).isEqualTo("CSV has 9 invalid row(s); no dues were changed");
        assertThat(body.get("invalidRows").asInt()).isEqualTo(9);
        List<String> errors = new ArrayList<>();
        body.get("errors").forEach(e -> errors.add(e.get("row").asLong() + ": " + e.get("message").asText()));
        assertThat(errors).containsExactly(
                "3: libraryDue must not be negative; labDue is not a valid amount; feesDue is required",
                "4: Student not found: " + unknownId,
                "5: Student not found: nobody@college.edu",
                "6: Not a student account: " + hod.id(),
                "7: Invalid studentId",
                "8: Missing studentId or email",
                "9: libraryDue must have at most 2 decimal places; labDue is not a valid amount",
                "10: Invalid email",
                "12: Duplicate student (also in row 2)");

        // All-or-nothing: the valid row was not applied either.
        assertThat((BigDecimal) dues(ravi).get("library_due")).isEqualByComparingTo("5");
        assertThat(duesCount(asha, meera)).isZero();
    }

    @Test
    void structuralProblemsAreReportedClearly() {
        assertError(upload(lab, "studentId,libraryDue,labDue\n" + asha.id() + ",1,1\n"),
                HttpStatus.BAD_REQUEST, "Missing required column(s): feesDue");
        assertError(upload(lab, "name,libraryDue,labDue,feesDue\nAsha,1,1,1\n"),
                HttpStatus.BAD_REQUEST, "CSV needs a studentId or email column");
        assertError(upload(lab, "studentId,libraryDue,labDue,feesDue,Library Due\n" + asha.id() + ",1,1,1,1\n"),
                HttpStatus.BAD_REQUEST, "Duplicate column: libraryDue");
        assertError(upload(lab, "studentId,libraryDue,labDue,feesDue\n"),
                HttpStatus.BAD_REQUEST, "CSV has no data rows");
        assertError(upload(lab, "studentId,libraryDue,labDue,feesDue\n\"" + asha.id() + ",1,1,1\n"),
                HttpStatus.BAD_REQUEST, "Malformed CSV: unbalanced quotes or stray characters");
        assertError(upload(lab, new byte[] {'s', 't', (byte) 0xC3, (byte) 0x28, '\n'}),
                HttpStatus.BAD_REQUEST, "CSV must be UTF-8 encoded text");
        assertError(upload(lab, new byte[0]), HttpStatus.BAD_REQUEST, "No file uploaded");
        assertError(upload(lab, (byte[]) null), HttpStatus.BAD_REQUEST, "No file uploaded");

        StringBuilder big = new StringBuilder("studentId,libraryDue,labDue,feesDue\n");
        for (int i = 0; i <= CsvDuesImportService.MAX_ROWS; i++) {
            big.append(asha.id()).append(",1,1,1\n");
        }
        assertError(upload(lab, big.toString()), HttpStatus.BAD_REQUEST,
                "CSV has more than " + CsvDuesImportService.MAX_ROWS + " rows");
        assertThat(duesCount(asha)).isZero();
    }

    @Test
    void onlyLabMayUpload() {
        String csv = "studentId,libraryDue,labDue,feesDue\n" + asha.id() + ",1,1,1\n";
        assertError(upload(hod, csv), HttpStatus.FORBIDDEN, "Only lab can upload CSV");
        assertError(upload(asha, csv), HttpStatus.FORBIDDEN, "Only lab can upload CSV");
        assertThat(upload(null, csv).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(duesCount(asha)).isZero();
    }

    @Test
    void errorListIsCappedButCountIsComplete() {
        StringBuilder csv = new StringBuilder("studentId,libraryDue,labDue,feesDue\n");
        for (int i = 0; i < CsvDuesImportService.MAX_LISTED_ERRORS + 20; i++) {
            csv.append(asha.id()).append(",-1,0,0\n");
        }
        ResponseEntity<JsonNode> response = upload(lab, csv.toString());
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().get("invalidRows").asInt())
                .isEqualTo(CsvDuesImportService.MAX_LISTED_ERRORS + 20);
        assertThat(response.getBody().get("errors").size()).isEqualTo(CsvDuesImportService.MAX_LISTED_ERRORS);
    }
}
