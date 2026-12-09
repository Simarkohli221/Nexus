package com.nexus.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.DocumentAnalysis;
import com.nexus.application.entity.DocumentType;
import com.nexus.auth.JwtService;
import com.nexus.auth.PasswordHasher;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.dues.Dues;
import com.nexus.dues.DuesRepository;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The application workflow over real HTTP, with real JWTs, against PostgreSQL. Nothing is
 * mocked: every request runs the controller, the service, Hibernate and the database
 * constraints and row locks.
 */
@PostgresIntegrationTest
class ApplicationWorkflowIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApplicationRepository applications;

    @Autowired
    private DuesRepository duesRepository;

    @Autowired
    private PasswordHasher hasher;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private static String passwordHash;

    private final List<String> createdUsers = new ArrayList<>();
    private TransactionTemplate tx;

    private Actor student;
    private Actor otherStudent;
    private Actor lab;
    private Actor lab2;
    private Actor hod;
    private Actor principal;

    record Actor(String id, String name, String email, String token) {
    }

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        if (passwordHash == null) {
            passwordHash = hasher.hash("secret123");
        }
        student = actor("Asha Student", Role.STUDENT);
        otherStudent = actor("Ravi Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
        lab2 = actor("Lab Two", Role.LAB);
        hod = actor("Hod", Role.HOD);
        principal = actor("Principal", Role.PRINCIPAL);
    }

    @AfterEach
    void cleanUp() {
        for (String id : createdUsers) {
            jdbc.update("delete from applications where student_id = ?", id);
            jdbc.update("delete from dues where student_id = ?", id);
        }
        users.deleteAllById(createdUsers);
    }

    // --- helpers ------------------------------------------------------------------------

    private Actor actor(String name, Role role) {
        String email = role.value() + "." + ObjectIdGenerator.generate() + "@college.edu";
        User user = users.saveAndFlush(new User(name, email, passwordHash, role));
        createdUsers.add(user.getId());
        return new Actor(user.getId(), name, email, jwtService.issue(user.getId(), role));
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, Actor actor, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (actor != null) {
            headers.setBearerAuth(actor.token());
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> create(Actor actor) {
        return call(HttpMethod.POST, "/applications", actor, null);
    }

    private List<JsonNode> list(Actor actor) {
        ResponseEntity<JsonNode> response = call(HttpMethod.GET, "/applications", actor, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().isArray()).isTrue();
        List<JsonNode> result = new ArrayList<>();
        response.getBody().forEach(result::add);
        return result;
    }

    private List<String> listIds(Actor actor) {
        return list(actor).stream().map(a -> a.get("_id").asText()).toList();
    }

    private ResponseEntity<JsonNode> approve(String id, Actor actor) {
        return call(HttpMethod.PUT, "/applications/" + id + "/approve", actor, null);
    }

    private ResponseEntity<JsonNode> approve(String id, Actor actor, Map<String, ?> body) {
        return call(HttpMethod.PUT, "/applications/" + id + "/approve", actor, body);
    }

    private ResponseEntity<JsonNode> reject(String id, Actor actor, Map<String, ?> body) {
        return call(HttpMethod.PUT, "/applications/" + id + "/reject", actor, body);
    }

    /** Creates an application for the student over HTTP and returns its id. */
    private String newApplication(Actor actor) {
        ResponseEntity<JsonNode> response = create(actor);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("application").get("_id").asText();
    }

    /**
     * Stores documents directly: upload/OCR is a later module, so tests attach them through
     * the entity, as the upload endpoint will.
     */
    private void addDocuments(String applicationId, DocumentType... types) {
        tx.executeWithoutResult(status -> {
            Application application = applications.findById(applicationId).orElseThrow();
            for (DocumentType type : types) {
                application.storeDocument(type, type.value() + "-clearance.pdf", randomStorageKey(),
                        "application/pdf", 2048L, Instant.now(),
                        DocumentAnalysis.completed("Clearance", type.value() + " looks fine", List.of(), Instant.now()));
            }
        });
    }

    /** Documents attached here have no file on disk; only their metadata matters to the workflow. */
    private static String randomStorageKey() {
        return ObjectIdGenerator.generate() + ObjectIdGenerator.generate() + "0123456789abcdef";
    }

    private void addAllDocuments(String applicationId) {
        addDocuments(applicationId, DocumentType.ID, DocumentType.LIBRARY, DocumentType.LAB);
    }

    private void setAiIssues(String applicationId, List<String> issues) {
        tx.executeWithoutResult(status -> applications.findById(applicationId).orElseThrow()
                .setAiAnalysis("Clearance documents reviewed", "clearance_form", issues));
    }

    /** A ready-to-review application: created over HTTP with every document attached. */
    private String readyApplication(Actor actor) {
        String id = newApplication(actor);
        addAllDocuments(id);
        return id;
    }

    private String status(String id) {
        return jdbc.queryForObject("select status from applications where id = ?", String.class, id);
    }

    private String stage(String id) {
        return jdbc.queryForObject("select current_stage from applications where id = ?", String.class, id);
    }

    private List<Map<String, Object>> timelineRows(String id) {
        return jdbc.queryForList("select role, action, comment from application_timeline "
                + "where application_id = ? order by occurred_at, id", id);
    }

    private static List<String> actions(JsonNode application) {
        List<String> result = new ArrayList<>();
        application.get("timeline").forEach(t -> result.add(t.get("role").asText() + ":" + t.get("action").asText()));
        return result;
    }

    private static JsonNode lastTimelineEntry(JsonNode application) {
        JsonNode timeline = application.get("timeline");
        return timeline.get(timeline.size() - 1);
    }

    private static void assertError(ResponseEntity<JsonNode> response, HttpStatus status, String message) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody().get("message").asText()).isEqualTo(message);
    }

    // --- creation -----------------------------------------------------------------------

    @Nested
    class Creation {

        @Test
        void studentCreatesPendingLabApplicationInNodeShape() {
            ResponseEntity<JsonNode> response = create(student);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(response.getBody().get("message").asText()).isEqualTo("Application created successfully");
            JsonNode app = response.getBody().get("application");
            assertThat(app.get("_id").asText()).matches("[0-9a-f]{24}");
            assertThat(app.get("studentId").get("_id").asText()).isEqualTo(student.id());
            assertThat(app.get("studentId").get("name").asText()).isEqualTo(student.name());
            assertThat(app.get("studentId").get("email").asText()).isEqualTo(student.email());
            assertThat(app.get("studentId").has("password")).isFalse();
            assertThat(app.get("studentId").has("passwordHash")).isFalse();
            assertThat(app.get("status").asText()).isEqualTo("pending");
            assertThat(app.get("currentStage").asText()).isEqualTo("lab");
            assertThat(app.get("documents").isArray()).isTrue();
            assertThat(app.get("documents")).isEmpty();
            JsonNode ai = app.get("aiAnalysis");
            assertThat(ai.has("summary")).isTrue();
            assertThat(ai.has("document_type")).isTrue();
            assertThat(ai.get("issues").isArray()).isTrue();
            assertThat(app.get("createdAt").asText()).isNotBlank();
            assertThat(app.get("updatedAt").asText()).isNotBlank();

            JsonNode created = app.get("timeline").get(0);
            assertThat(app.get("timeline")).hasSize(1);
            assertThat(created.get("_id").asText()).matches("[0-9a-f]{24}");
            assertThat(created.get("role").asText()).isEqualTo("student");
            assertThat(created.get("action").asText()).isEqualTo("created");
            assertThat(created.get("comment").asText()).isEqualTo("Application submitted");
            assertThat(Instant.parse(created.get("date").asText())).isNotNull();

            String id = app.get("_id").asText();
            assertThat(status(id)).isEqualTo("pending");
            assertThat(stage(id)).isEqualTo("lab");
            assertThat(timelineRows(id)).hasSize(1);
        }

        @Test
        void onlyStudentsCanCreate() {
            for (Actor staff : List.of(lab, hod, principal)) {
                assertError(create(staff), HttpStatus.FORBIDDEN, "Only students can create applications");
            }
            assertThat(jdbc.queryForObject("select count(*) from applications where student_id in (?, ?, ?)",
                    Integer.class, lab.id(), hod.id(), principal.id())).isZero();
        }

        @Test
        void requiresAuthentication() {
            assertError(create(null), HttpStatus.UNAUTHORIZED, "No token, access denied");
            assertError(call(HttpMethod.GET, "/applications", null, null), HttpStatus.UNAUTHORIZED,
                    "No token, access denied");
            assertThat(call(HttpMethod.PUT, "/applications/" + ObjectIdGenerator.generate() + "/approve", null, null)
                    .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        @Test
        void secondActiveApplicationIsRefused() {
            newApplication(student);

            assertError(create(student), HttpStatus.BAD_REQUEST, "You already have an active application");
            assertThat(jdbc.queryForObject("select count(*) from applications where student_id = ?", Integer.class,
                    student.id())).isEqualTo(1);
        }

        @Test
        void blockedApplicationAlsoCountsAsActive() {
            String id = newApplication(student);
            jdbc.update("update applications set status = 'blocked' where id = ?", id);

            assertError(create(student), HttpStatus.BAD_REQUEST, "You already have an active application");
        }

        @Test
        void concurrentCreatesLeaveExactlyOneActiveApplication() throws Exception {
            int attempts = 8;
            ExecutorService pool = Executors.newFixedThreadPool(attempts);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<ResponseEntity<JsonNode>>> futures = new ArrayList<>();
                for (int i = 0; i < attempts; i++) {
                    futures.add(pool.submit(() -> {
                        start.await();
                        return create(student);
                    }));
                }
                start.countDown();
                int created = 0;
                for (Future<ResponseEntity<JsonNode>> future : futures) {
                    ResponseEntity<JsonNode> response = future.get(30, TimeUnit.SECONDS);
                    if (response.getStatusCode() == HttpStatus.CREATED) {
                        created++;
                    } else {
                        assertError(response, HttpStatus.BAD_REQUEST, "You already have an active application");
                    }
                }
                assertThat(created).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }
            assertThat(jdbc.queryForObject("select count(*) from applications where student_id = ?", Integer.class,
                    student.id())).isEqualTo(1);
        }
    }

    // --- listing ------------------------------------------------------------------------

    @Nested
    class Listing {

        @Test
        void studentSeesOnlyOwnApplicationsNewestFirst() {
            String first = readyApplication(student);
            assertThat(reject(first, lab, Map.of("comment", "Wrong form")).getStatusCode()).isEqualTo(HttpStatus.OK);
            String second = newApplication(student);
            String others = newApplication(otherStudent);

            List<JsonNode> mine = list(student);
            assertThat(mine).extracting(a -> a.get("_id").asText()).containsExactly(second, first);
            assertThat(mine).allSatisfy(a -> {
                assertThat(a.get("studentId").get("_id").asText()).isEqualTo(student.id());
                assertThat(a.get("studentId").get("email").asText()).isEqualTo(student.email());
            });
            assertThat(mine.get(1).get("status").asText()).isEqualTo("rejected");
            // Children of every listed application are loaded, not only of the first one.
            assertThat(actions(mine.get(0))).containsExactly("student:created");
            assertThat(actions(mine.get(1))).containsExactly("student:created", "lab:rejected");
            assertThat(mine.get(1).get("documents")).hasSize(3);
            assertThat(listIds(otherStudent)).containsExactly(others);
        }

        @Test
        void staffSeePendingApplicationsAtTheirStageWithStudentInfo() {
            String atLab = readyApplication(student);
            String atHod = readyApplication(otherStudent);
            assertThat(approve(atHod, lab).getStatusCode()).isEqualTo(HttpStatus.OK);

            JsonNode labEntry = list(lab).stream()
                    .filter(a -> a.get("_id").asText().equals(atLab)).findFirst().orElseThrow();
            assertThat(labEntry.get("studentId").get("_id").asText()).isEqualTo(student.id());
            assertThat(labEntry.get("studentId").get("name").asText()).isEqualTo(student.name());
            assertThat(labEntry.get("studentId").get("email").asText()).isEqualTo(student.email());
            assertThat(labEntry.get("documents")).hasSize(3);
            assertThat(labEntry.get("documents").get(0).has("url")).isTrue();
            assertThat(labEntry.get("documents").get(0).has("name")).isTrue();
            assertThat(labEntry.get("documents").get(0).has("type")).isTrue();

            assertThat(listIds(lab)).contains(atLab).doesNotContain(atHod);

            // Several applications in one queue: each keeps its own documents, issues and timeline.
            String secondAtLab = readyApplication(actor("Third Student", Role.STUDENT));
            setAiIssues(secondAtLab, List.of("Photo slightly blurry"));
            List<JsonNode> queue = list(lab).stream()
                    .filter(a -> List.of(atLab, secondAtLab).contains(a.get("_id").asText())).toList();
            assertThat(queue).hasSize(2).allSatisfy(a -> {
                assertThat(a.get("documents")).hasSize(3);
                assertThat(actions(a)).containsExactly("student:created");
            });
            assertThat(queue).extracting(a -> a.get("aiAnalysis").get("issues").size()).containsExactly(0, 1);
            assertThat(listIds(lab2)).contains(atLab);
            assertThat(listIds(hod)).contains(atHod).doesNotContain(atLab);
            assertThat(listIds(principal)).doesNotContain(atLab, atHod);
        }

        @Test
        void decidedApplicationsLeaveTheQueue() {
            String rejected = readyApplication(student);
            reject(rejected, lab, null);

            assertThat(listIds(lab)).doesNotContain(rejected);
            assertThat(listIds(hod)).doesNotContain(rejected);
        }
    }

    // --- approval workflow --------------------------------------------------------------

    @Nested
    class Approval {

        @Test
        void progressesLabHodPrincipalToApprovedCompleted() {
            String id = readyApplication(student);

            ResponseEntity<JsonNode> labApproval = approve(id, lab);
            assertThat(labApproval.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(labApproval.getBody().get("message").asText()).isEqualTo("Application approved successfully");
            JsonNode app = labApproval.getBody().get("application");
            assertThat(app.get("status").asText()).isEqualTo("pending");
            assertThat(app.get("currentStage").asText()).isEqualTo("hod");
            assertThat(lastTimelineEntry(app).get("comment").asText()).isEqualTo("lab approved the application");

            app = approve(id, hod).getBody().get("application");
            assertThat(app.get("status").asText()).isEqualTo("pending");
            assertThat(app.get("currentStage").asText()).isEqualTo("principal");

            ResponseEntity<JsonNode> finalApproval = approve(id, principal, Map.of("comment", "Cleared for graduation"));
            assertThat(finalApproval.getStatusCode()).isEqualTo(HttpStatus.OK);
            app = finalApproval.getBody().get("application");
            assertThat(app.get("status").asText()).isEqualTo("approved");
            assertThat(app.get("currentStage").asText()).isEqualTo("completed");
            assertThat(actions(app)).containsExactly(
                    "student:created", "lab:approved", "hod:approved", "principal:approved");
            assertThat(lastTimelineEntry(app).get("comment").asText()).isEqualTo("Cleared for graduation");

            assertThat(status(id)).isEqualTo("approved");
            assertThat(stage(id)).isEqualTo("completed");
            assertThat(timelineRows(id)).extracting(r -> r.get("action"))
                    .containsExactly("created", "approved", "approved", "approved");
            assertThat(listIds(student)).containsExactly(id);
        }

        @Test
        void onlyTheCurrentStageRoleMayApprove() {
            String id = readyApplication(student);

            assertError(approve(id, hod), HttpStatus.FORBIDDEN, "You are not allowed to approve at this stage");
            assertError(approve(id, principal), HttpStatus.FORBIDDEN, "You are not allowed to approve at this stage");
            assertError(approve(id, student), HttpStatus.FORBIDDEN, "You are not allowed to approve at this stage");
            assertError(approve(id, otherStudent), HttpStatus.FORBIDDEN, "You are not allowed to approve at this stage");

            approve(id, lab);
            assertError(approve(id, lab), HttpStatus.FORBIDDEN, "You are not allowed to approve at this stage");
            assertError(approve(id, principal), HttpStatus.FORBIDDEN, "You are not allowed to approve at this stage");

            assertThat(stage(id)).isEqualTo("hod");
            assertThat(timelineRows(id)).hasSize(2);
        }

        @Test
        void finishedApplicationsCannotBeApprovedOrRejectedAgain() {
            String id = readyApplication(student);
            approve(id, lab);
            approve(id, hod);
            approve(id, principal);

            assertError(approve(id, principal), HttpStatus.BAD_REQUEST, "Application already approved");
            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Application already approved");
            assertError(reject(id, principal, Map.of("comment", "late")), HttpStatus.BAD_REQUEST,
                    "Cannot reject an already approved application");

            String rejected = readyApplication(otherStudent);
            reject(rejected, lab, Map.of("comment", "No"));
            assertError(approve(rejected, lab), HttpStatus.BAD_REQUEST, "Application already rejected");
            assertError(reject(rejected, lab, null), HttpStatus.BAD_REQUEST, "Application already rejected");

            assertThat(timelineRows(id)).hasSize(4);
            assertThat(timelineRows(rejected)).hasSize(2);
        }

        @Test
        void blockedApplicationCannotBeApprovedButCanBeRejected() {
            String id = readyApplication(student);
            jdbc.update("update applications set status = 'blocked' where id = ?", id);

            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Application is blocked and cannot be approved");
            assertThat(stage(id)).isEqualTo("lab");

            assertThat(reject(id, lab, Map.of("comment", "Blocked by office")).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(status(id)).isEqualTo("rejected");
        }

        @Test
        void invalidAndUnknownIds() {
            assertError(approve("not-an-id", lab), HttpStatus.BAD_REQUEST, "Invalid application id");
            assertError(reject("123", lab, null), HttpStatus.BAD_REQUEST, "Invalid application id");
            assertError(approve(ObjectIdGenerator.generate(), lab), HttpStatus.NOT_FOUND, "Application not found");
            assertError(reject(ObjectIdGenerator.generate(), lab, null), HttpStatus.NOT_FOUND,
                    "Application not found");
        }

        @Test
        void upperCaseIdIsAcceptedLikeMongo() {
            String id = readyApplication(student);
            assertThat(approve(id.toUpperCase(), lab).getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        @Test
        void overlongCommentIsRejectedByValidation() {
            String id = readyApplication(student);
            ResponseEntity<JsonNode> response = approve(id, lab, Map.of("comment", "x".repeat(1001)));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(stage(id)).isEqualTo("lab");
        }
    }

    // --- gates --------------------------------------------------------------------------

    @Nested
    class Gates {

        @Test
        void allThreeDocumentsAreRequiredAtEveryApproval() {
            String id = newApplication(student);
            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Missing documents: id, library, lab");

            addDocuments(id, DocumentType.ID);
            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Missing documents: library, lab");

            addDocuments(id, DocumentType.LAB);
            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Missing documents: library");

            assertThat(stage(id)).isEqualTo("lab");
            assertThat(timelineRows(id)).hasSize(1);

            addDocuments(id, DocumentType.LIBRARY);
            assertThat(approve(id, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(stage(id)).isEqualTo("hod");
        }

        @Test
        void outstandingDuesBlockApprovalAndAreReturned() {
            String id = readyApplication(student);
            Dues dues = duesRepository.saveAndFlush(new Dues(student.id(), new BigDecimal("50.00"), BigDecimal.ZERO,
                    BigDecimal.ZERO));

            ResponseEntity<JsonNode> response = approve(id, lab);
            assertError(response, HttpStatus.BAD_REQUEST, "Clear pending dues before approval");
            JsonNode body = response.getBody().get("dues");
            assertThat(body.get("_id").asText()).isEqualTo(dues.getId());
            assertThat(body.get("studentId").asText()).isEqualTo(student.id());
            assertThat(body.get("libraryDue").decimalValue()).isEqualByComparingTo("50");
            assertThat(body.get("labDue").decimalValue()).isEqualByComparingTo("0");
            assertThat(body.get("feesDue").decimalValue()).isEqualByComparingTo("0");
            assertThat(body.get("status").asText()).isEqualTo("pending");
            assertThat(stage(id)).isEqualTo("lab");
            assertThat(status(id)).isEqualTo("pending");
            assertThat(timelineRows(id)).hasSize(1);

            jdbc.update("update dues set library_due = 0, fees_due = 0.01 where id = ?", dues.getId());
            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Clear pending dues before approval");

            jdbc.update("update dues set fees_due = 0 where id = ?", dues.getId());
            assertThat(approve(id, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        @Test
        void duesGateAlsoAppliesAtLaterStages() {
            String id = readyApplication(student);
            approve(id, lab);
            duesRepository.saveAndFlush(new Dues(student.id(), BigDecimal.ZERO, new BigDecimal("120.00"),
                    BigDecimal.ZERO));

            assertError(approve(id, hod), HttpStatus.BAD_REQUEST, "Clear pending dues before approval");
            assertThat(stage(id)).isEqualTo("hod");
        }

        @Test
        void studentWithoutDuesRecordPasses() {
            String id = readyApplication(student);
            assertThat(duesRepository.findByStudentId(student.id())).isEmpty();
            assertThat(approve(id, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        @Test
        void criticalAiIssueAutoRejectsAndRecordsTheReason() {
            String id = readyApplication(student);
            setAiIssues(id, List.of("Photo is slightly blurry", "Library dues outstanding", "Name MISMATCH"));

            ResponseEntity<JsonNode> response = approve(id, lab);

            assertError(response, HttpStatus.BAD_REQUEST, "Application rejected due to critical document issues");
            JsonNode app = response.getBody().get("application");
            assertThat(app.get("status").asText()).isEqualTo("rejected");
            assertThat(app.get("currentStage").asText()).isEqualTo("lab");
            assertThat(app.get("aiAnalysis").get("issues")).hasSize(3);
            assertThat(app.get("aiAnalysis").get("document_type").asText()).isEqualTo("clearance_form");
            JsonNode entry = lastTimelineEntry(app);
            assertThat(entry.get("role").asText()).isEqualTo("lab");
            assertThat(entry.get("action").asText()).isEqualTo("auto-rejected");
            assertThat(entry.get("comment").asText())
                    .isEqualTo("AI detected critical issues: Library dues outstanding; Name MISMATCH");

            // Committed, not rolled back with the 400 response.
            assertThat(status(id)).isEqualTo("rejected");
            assertThat(timelineRows(id)).extracting(r -> r.get("action")).containsExactly("created", "auto-rejected");
            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Application already rejected");
        }

        @Test
        void aiCheckRunsAtEveryStage() {
            String id = readyApplication(student);
            approve(id, lab);
            setAiIssues(id, List.of("Seal looks fake"));

            assertError(approve(id, hod), HttpStatus.BAD_REQUEST, "Application rejected due to critical document issues");
            assertThat(status(id)).isEqualTo("rejected");
            assertThat(stage(id)).isEqualTo("hod");
        }

        @Test
        void nonCriticalAiIssuesDoNotBlock() {
            String id = readyApplication(student);
            setAiIssues(id, List.of("Photo is slightly blurry", "Stamp partially visible"));

            assertThat(approve(id, lab).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(stage(id)).isEqualTo("hod");
        }

        @Test
        void documentGateIsCheckedBeforeDuesAndAi() {
            String id = newApplication(student);
            setAiIssues(id, List.of("Fake document"));
            duesRepository.saveAndFlush(new Dues(student.id(), BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO));

            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Missing documents: id, library, lab");
            assertThat(status(id)).isEqualTo("pending");

            addAllDocuments(id);
            assertError(approve(id, lab), HttpStatus.BAD_REQUEST, "Clear pending dues before approval");
            assertThat(status(id)).isEqualTo("pending");
        }
    }

    // --- rejection & resubmission -------------------------------------------------------

    @Nested
    class Rejection {

        @Test
        void manualRejectKeepsStageAndRecordsTheFrontendComment() {
            String id = readyApplication(student);
            approve(id, lab);

            ResponseEntity<JsonNode> response = reject(id, hod, Map.of("comment", "Lab clearance form unsigned"));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody().get("message").asText()).isEqualTo("Application rejected successfully");
            JsonNode app = response.getBody().get("application");
            assertThat(app.get("status").asText()).isEqualTo("rejected");
            assertThat(app.get("currentStage").asText()).isEqualTo("hod");
            JsonNode entry = lastTimelineEntry(app);
            assertThat(entry.get("role").asText()).isEqualTo("hod");
            assertThat(entry.get("action").asText()).isEqualTo("rejected");
            assertThat(entry.get("comment").asText()).isEqualTo("Lab clearance form unsigned");
            assertThat(actions(app)).containsExactly("student:created", "lab:approved", "hod:rejected");
        }

        @Test
        void reasonTakesPrecedenceAndEmptyBodyUsesDefault() {
            String withReason = readyApplication(student);
            reject(withReason, lab, Map.of("reason", "Reason text", "comment", "Comment text"));
            assertThat(timelineRows(withReason).get(1).get("comment")).isEqualTo("Reason text");

            String withoutBody = readyApplication(otherStudent);
            reject(withoutBody, lab, null);
            assertThat(timelineRows(withoutBody).get(1).get("comment")).isEqualTo("No reason provided");
        }

        @Test
        void onlyTheCurrentStageRoleMayReject() {
            String id = readyApplication(student);

            assertError(reject(id, hod, null), HttpStatus.FORBIDDEN, "You are not allowed to reject at this stage");
            assertError(reject(id, principal, null), HttpStatus.FORBIDDEN, "You are not allowed to reject at this stage");
            assertError(reject(id, student, null), HttpStatus.FORBIDDEN, "You are not allowed to reject at this stage");
            assertThat(status(id)).isEqualTo("pending");
        }

        @Test
        void rejectedStudentCanResubmitWithoutBypassingTheRules() {
            String first = readyApplication(student);
            setAiIssues(first, List.of("Name mismatch"));
            approve(first, lab);
            assertThat(status(first)).isEqualTo("rejected");

            String second = newApplication(student);
            assertThat(second).isNotEqualTo(first);

            // The old application keeps its full history.
            assertThat(status(first)).isEqualTo("rejected");
            assertThat(timelineRows(first)).extracting(r -> r.get("action")).containsExactly("created", "auto-rejected");

            // The new one starts over: lab stage, fresh timeline, no documents, no AI analysis.
            JsonNode fresh = list(student).get(0);
            assertThat(fresh.get("_id").asText()).isEqualTo(second);
            assertThat(fresh.get("currentStage").asText()).isEqualTo("lab");
            assertThat(fresh.get("documents")).isEmpty();
            assertThat(fresh.get("aiAnalysis").get("issues")).isEmpty();
            assertThat(actions(fresh)).containsExactly("student:created");

            // Every gate applies again, and it is still the only active application.
            assertError(approve(second, lab), HttpStatus.BAD_REQUEST, "Missing documents: id, library, lab");
            assertError(create(student), HttpStatus.BAD_REQUEST, "You already have an active application");
            addAllDocuments(second);
            duesRepository.saveAndFlush(new Dues(student.id(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE));
            assertError(approve(second, lab), HttpStatus.BAD_REQUEST, "Clear pending dues before approval");

            assertThat(jdbc.queryForObject("select count(*) from applications where student_id = ? "
                    + "and status in ('pending', 'blocked')", Integer.class, student.id())).isEqualTo(1);
        }
    }

    // --- concurrency --------------------------------------------------------------------

    @Nested
    class Concurrency {

        /**
         * Holds the application's row lock from a separate connection, sends both requests,
         * waits until both are blocked on that lock, then releases it: the two requests are
         * guaranteed to overlap.
         */
        private List<ResponseEntity<JsonNode>> raceOnLockedRow(String applicationId,
                                                               List<Callable<ResponseEntity<JsonNode>>> requests)
                throws Exception {
            ExecutorService pool = Executors.newFixedThreadPool(requests.size());
            try (Connection holder = dataSource.getConnection()) {
                holder.setAutoCommit(false);
                try (PreparedStatement lock = holder.prepareStatement(
                        "select id from applications where id = ? for update")) {
                    lock.setString(1, applicationId);
                    lock.executeQuery().close();
                }
                List<Future<ResponseEntity<JsonNode>>> futures = new ArrayList<>();
                requests.forEach(r -> futures.add(pool.submit(r)));
                awaitLockWaiters(requests.size());
                holder.rollback();

                List<ResponseEntity<JsonNode>> responses = new ArrayList<>();
                for (Future<ResponseEntity<JsonNode>> future : futures) {
                    responses.add(future.get(30, TimeUnit.SECONDS));
                }
                return responses;
            } finally {
                pool.shutdownNow();
            }
        }

        private void awaitLockWaiters(int expected) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (System.nanoTime() < deadline) {
                Integer waiting = jdbc.queryForObject("""
                        select count(*) from pg_stat_activity
                        where datname = current_database() and wait_event_type = 'Lock'
                          and query ilike '%from applications%for%update%'""", Integer.class);
                if (waiting != null && waiting >= expected) {
                    return;
                }
                Thread.sleep(25);
            }
            throw new AssertionError("Requests did not reach the row lock within 20 seconds");
        }

        @Test
        void concurrentApprovalsAtTheSameStageApplyOnce() throws Exception {
            String id = readyApplication(student);

            List<ResponseEntity<JsonNode>> responses = raceOnLockedRow(id, List.of(
                    () -> approve(id, lab), () -> approve(id, lab2)));

            assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.OK).hasSize(1);
            assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.FORBIDDEN).singleElement()
                    .satisfies(r -> assertThat(r.getBody().get("message").asText())
                            .isEqualTo("You are not allowed to approve at this stage"));
            assertThat(stage(id)).isEqualTo("hod");
            assertThat(timelineRows(id)).extracting(r -> r.get("action")).containsExactly("created", "approved");
        }

        @Test
        void concurrentFinalApprovalsCompleteOnce() throws Exception {
            String id = readyApplication(student);
            approve(id, lab);
            approve(id, hod);
            Actor principal2 = actor("Principal Two", Role.PRINCIPAL);

            List<ResponseEntity<JsonNode>> responses = raceOnLockedRow(id, List.of(
                    () -> approve(id, principal), () -> approve(id, principal2)));

            assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.OK).hasSize(1);
            assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.BAD_REQUEST).singleElement()
                    .satisfies(r -> assertThat(r.getBody().get("message").asText())
                            .isEqualTo("Application already approved"));
            assertThat(status(id)).isEqualTo("approved");
            assertThat(timelineRows(id)).filteredOn(r -> "principal".equals(r.get("role"))).hasSize(1);
        }

        @Test
        void concurrentApproveAndRejectProduceOneDecision() throws Exception {
            String id = readyApplication(student);

            List<ResponseEntity<JsonNode>> responses = raceOnLockedRow(id, List.of(
                    () -> approve(id, lab), () -> reject(id, lab2, Map.of("comment", "Race"))));

            assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.OK).hasSize(1);
            assertThat(responses).filteredOn(r -> r.getStatusCode().is4xxClientError()).hasSize(1);
            List<Map<String, Object>> timeline = timelineRows(id);
            assertThat(timeline).hasSize(2);
            Map<String, Object> decision = timeline.get(1);
            if ("approved".equals(decision.get("action"))) {
                assertThat(stage(id)).isEqualTo("hod");
                assertThat(status(id)).isEqualTo("pending");
            } else {
                assertThat(decision.get("action")).isEqualTo("rejected");
                assertThat(status(id)).isEqualTo("rejected");
                assertThat(stage(id)).isEqualTo("lab");
            }
        }
    }

    // --- persistence details ------------------------------------------------------------

    @Nested
    class Persistence {

        @Test
        void aiIssuesAreReplacedInOrderAndDocumentsReplacedPerType() {
            String id = newApplication(student);
            setAiIssues(id, List.of("a", "b", "c"));
            setAiIssues(id, List.of("x", "y"));
            setAiIssues(id, List.of("x", "y", "z", "w"));

            assertThat(jdbc.queryForList("select issue from application_ai_issues where application_id = ? "
                    + "order by position", String.class, id)).containsExactly("x", "y", "z", "w");

            addDocuments(id, DocumentType.ID);
            tx.executeWithoutResult(s -> applications.findById(id).orElseThrow().storeDocument(DocumentType.ID,
                    "new-id.pdf", randomStorageKey(), "application/pdf", 10L, Instant.now(),
                    DocumentAnalysis.notAnalysed()));
            Map<String, Object> row = jdbc.queryForMap(
                    "select count(*) over () as n, name from application_documents where application_id = ?", id);
            assertThat(((Number) row.get("n")).intValue()).isEqualTo(1);
            assertThat(row.get("name")).isEqualTo("new-id.pdf");
        }

        @Test
        void deletingAnApplicationCascadesToItsChildren() {
            String id = readyApplication(student);
            setAiIssues(id, List.of("x"));
            jdbc.update("delete from applications where id = ?", id);

            Map<String, Object> counts = new HashMap<>();
            for (String table : List.of("application_documents", "application_timeline", "application_ai_issues")) {
                counts.put(table, jdbc.queryForObject("select count(*) from " + table + " where application_id = ?",
                        Integer.class, id));
            }
            assertThat(counts).containsOnly(Map.entry("application_documents", 0),
                    Map.entry("application_timeline", 0), Map.entry("application_ai_issues", 0));
        }
    }
}
