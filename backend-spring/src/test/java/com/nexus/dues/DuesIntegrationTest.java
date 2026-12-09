package com.nexus.dues;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The dues API over real HTTP against PostgreSQL. */
@PostgresIntegrationTest
class DuesIntegrationTest extends ApiTestSupport {

    private Actor student;
    private Actor otherStudent;
    private Actor lab;
    private Actor hod;

    @BeforeEach
    void setUp() {
        student = actor("Asha Student", Role.STUDENT);
        otherStudent = actor("Ravi Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
        hod = actor("Hod", Role.HOD);
    }

    private ResponseEntity<JsonNode> set(String path, Actor actor, Map<String, ?> body) {
        return call(HttpMethod.POST, path, actor, body);
    }

    private ResponseEntity<JsonNode> get(String studentId, Actor actor) {
        return call(HttpMethod.GET, "/dues/" + studentId, actor, null);
    }

    private Map<String, Object> dbRow(String studentId) {
        return jdbc.queryForMap("select library_due, lab_due, fees_due, status from dues where student_id = ?",
                studentId);
    }

    @Test
    void labSetsDuesThroughBothRoutesWithPartialUpdatesAndDerivedStatus() {
        ResponseEntity<JsonNode> created = set("/dues/set", lab,
                Map.of("studentId", student.id(), "libraryDue", 150, "labDue", "20.50", "feesDue", 0));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody().get("message").asText()).isEqualTo("Dues updated");
        JsonNode dues = created.getBody().get("dues");
        assertThat(dues.get("_id").asText()).matches("[0-9a-f]{24}");
        assertThat(dues.get("studentId").asText()).isEqualTo(student.id());
        assertThat(dues.get("libraryDue").decimalValue()).isEqualByComparingTo("150");
        assertThat(dues.get("labDue").decimalValue()).isEqualByComparingTo("20.50");
        assertThat(dues.get("status").asText()).isEqualTo("pending");

        // The React client's route; only feesDue given, the others are kept.
        ResponseEntity<JsonNode> partial = set("/dues", lab, Map.of("studentId", student.id(), "feesDue", 999.99));
        assertThat(partial.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> row = dbRow(student.id());
        assertThat((BigDecimal) row.get("library_due")).isEqualByComparingTo("150.00");
        assertThat((BigDecimal) row.get("lab_due")).isEqualByComparingTo("20.50");
        assertThat((BigDecimal) row.get("fees_due")).isEqualByComparingTo("999.99");
        assertThat(row.get("status")).isEqualTo("pending");

        ResponseEntity<JsonNode> cleared = set("/dues", lab,
                Map.of("studentId", student.id(), "libraryDue", 0, "labDue", 0, "feesDue", 0));
        assertThat(cleared.getBody().get("dues").get("status").asText()).isEqualTo("cleared");
        assertThat(dbRow(student.id()).get("status")).isEqualTo("cleared");
        assertThat(jdbc.queryForObject("select count(*) from dues where student_id = ?", Integer.class,
                student.id())).isEqualTo(1);
    }

    @Test
    void studentReadsOnlyOwnDuesAndStaffReadAny() {
        set("/dues", lab, Map.of("studentId", student.id(), "libraryDue", 10));

        ResponseEntity<JsonNode> own = get(student.id(), student);
        assertThat(own.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(own.getBody().get("libraryDue").decimalValue()).isEqualByComparingTo("10");
        assertThat(own.getBody().get("status").asText()).isEqualTo("pending");

        assertError(get(student.id(), otherStudent), HttpStatus.FORBIDDEN, "Not authorized to view these dues");
        assertThat(get(student.id(), hod).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(student.id(), lab).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertError(get(otherStudent.id(), otherStudent), HttpStatus.NOT_FOUND, "No dues record found");
        assertError(get("not-an-id", hod), HttpStatus.BAD_REQUEST, "Invalid student id");
        assertThat(get(student.id(), null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void onlyLabMayUpdateDues() {
        Map<String, Object> body = Map.of("studentId", student.id(), "libraryDue", 5);
        assertError(set("/dues", student, body), HttpStatus.FORBIDDEN, "Only lab can update dues");
        assertError(set("/dues/set", hod, body), HttpStatus.FORBIDDEN, "Only lab can update dues");
        assertThat(set("/dues", null, body).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(jdbc.queryForObject("select count(*) from dues where student_id = ?", Integer.class,
                student.id())).isZero();
    }

    @Test
    void invalidAmountsAndTargetsAreRejectedWithoutChanges() {
        set("/dues", lab, Map.of("studentId", student.id(), "libraryDue", 10));

        assertError(set("/dues", lab, Map.of("studentId", student.id(), "libraryDue", -1)),
                HttpStatus.BAD_REQUEST, "libraryDue must not be negative");
        assertError(set("/dues", lab, Map.of("studentId", student.id(), "labDue", "1.005")),
                HttpStatus.BAD_REQUEST, "labDue must have at most 2 decimal places");
        assertError(set("/dues", lab, Map.of("studentId", student.id(), "feesDue", "10000000.01")),
                HttpStatus.BAD_REQUEST, "feesDue must not exceed 10000000.00");
        assertError(set("/dues", lab, Map.of("studentId", student.id(), "feesDue", "lots")),
                HttpStatus.BAD_REQUEST, "Malformed request body");
        assertError(set("/dues", lab, Map.of("libraryDue", 1)), HttpStatus.BAD_REQUEST, "studentId is required");
        assertError(set("/dues", lab, Map.of("studentId", "123", "libraryDue", 1)),
                HttpStatus.BAD_REQUEST, "Invalid student id");
        assertError(set("/dues", lab, Map.of("studentId", ObjectIdGenerator.generate(), "libraryDue", 1)),
                HttpStatus.NOT_FOUND, "Student not found");
        assertError(set("/dues", lab, Map.of("studentId", hod.id(), "libraryDue", 1)),
                HttpStatus.BAD_REQUEST, "Dues can only be set for student accounts");

        Map<String, Object> row = dbRow(student.id());
        assertThat((BigDecimal) row.get("library_due")).isEqualByComparingTo("10");
        assertThat((BigDecimal) row.get("lab_due")).isEqualByComparingTo("0");
        assertThat((BigDecimal) row.get("fees_due")).isEqualByComparingTo("0");
    }

    @Test
    void concurrentFirstUpdatesCreateExactlyOneRecord() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<ResponseEntity<JsonNode>>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Map<String, Object> body = new HashMap<>();
                body.put("studentId", student.id());
                body.put("libraryDue", 100 + i);
                results.add(pool.submit(() -> {
                    start.await();
                    return set("/dues", lab, body);
                }));
            }
            start.countDown();
            for (Future<ResponseEntity<JsonNode>> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS).getStatusCode()).isEqualTo(HttpStatus.OK);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from dues where student_id = ?", Integer.class,
                student.id())).isEqualTo(1);
        assertThat(dbRow(student.id()).get("status")).isEqualTo("pending");
    }

    @Test
    void duesSetThroughTheApiBlockApprovalUntilCleared() {
        String applicationId = pendingApplication(student);
        set("/dues", lab, Map.of("studentId", student.id(), "labDue", 75));

        ResponseEntity<JsonNode> blocked = call(HttpMethod.PUT, "/applications/" + applicationId + "/approve", lab,
                null);
        assertError(blocked, HttpStatus.BAD_REQUEST, "Clear pending dues before approval");

        set("/dues", lab, Map.of("studentId", student.id(), "labDue", 0));
        ResponseEntity<JsonNode> approved = call(HttpMethod.PUT, "/applications/" + applicationId + "/approve", lab,
                null);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
