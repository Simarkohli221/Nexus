package com.nexus.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.application.ApplicationRepository;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.DocumentAnalysis;
import com.nexus.application.entity.DocumentType;
import com.nexus.auth.JwtService;
import com.nexus.auth.PasswordHasher;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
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
 * Shared helpers for HTTP integration tests: real users with real JWTs, JSON calls through
 * the running server, and cleanup of everything the test's users own.
 */
public abstract class ApiTestSupport {

    @Autowired
    protected TestRestTemplate rest;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected UserRepository users;

    @Autowired
    protected ApplicationRepository applications;

    @Autowired
    protected PasswordHasher hasher;

    @Autowired
    protected JwtService jwtService;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    private static String passwordHash;

    private final List<String> createdUsers = new ArrayList<>();

    public record Actor(String id, String name, String email, String token) {
    }

    @AfterEach
    void deleteTestData() {
        for (String id : createdUsers) {
            jdbc.update("delete from payment_webhook_events where razorpay_order_id in "
                    + "(select razorpay_order_id from payments where student_id = ?)", id);
            jdbc.update("delete from payments where student_id = ?", id);
            jdbc.update("delete from applications where student_id = ?", id);
            jdbc.update("delete from dues where student_id = ?", id);
        }
        users.deleteAllById(createdUsers);
        createdUsers.clear();
    }

    /** Registers a user created through the API (registration or provisioning) for cleanup. */
    protected void track(String userId) {
        createdUsers.add(userId);
    }

    protected TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    protected Actor actor(String name, Role role) {
        if (passwordHash == null) {
            passwordHash = hasher.hash("secret123");
        }
        String email = role.value() + "." + ObjectIdGenerator.generate() + "@college.edu";
        User user = users.saveAndFlush(new User(name, email, passwordHash, role));
        createdUsers.add(user.getId());
        return new Actor(user.getId(), name, email, jwtService.issue(user.getId(), role));
    }

    protected ResponseEntity<JsonNode> call(HttpMethod method, String path, Actor actor, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (actor != null) {
            headers.setBearerAuth(actor.token());
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    protected static void assertError(ResponseEntity<JsonNode> response, HttpStatus status, String message) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody().get("message").asText()).isEqualTo(message);
    }

    /**
     * Runs the real workflow over HTTP up to final approval: the student creates the
     * application, documents are attached (with a completed analysis, as the upload endpoint
     * leaves them), and lab, HOD and principal approve.
     */
    protected String approvedApplication(Actor student, Actor lab, Actor hod, Actor principal) {
        String id = pendingApplication(student);
        for (Actor reviewer : List.of(lab, hod, principal)) {
            ResponseEntity<JsonNode> response = call(HttpMethod.PUT, "/applications/" + id + "/approve", reviewer, null);
            assertThat(response.getStatusCode()).as("approval by %s", reviewer.name()).isEqualTo(HttpStatus.OK);
        }
        return id;
    }

    /** A pending application at the lab stage with every document attached. */
    protected String pendingApplication(Actor student) {
        ResponseEntity<JsonNode> created = call(HttpMethod.POST, "/applications", student, null);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = created.getBody().get("application").get("_id").asText();
        tx().executeWithoutResult(status -> {
            Application application = applications.findById(id).orElseThrow();
            for (DocumentType type : List.of(DocumentType.ID, DocumentType.LIBRARY, DocumentType.LAB)) {
                application.storeDocument(type, type.value() + ".pdf",
                        ObjectIdGenerator.generate() + ObjectIdGenerator.generate() + "0123456789abcdef",
                        "application/pdf", 2048L, Instant.now(),
                        DocumentAnalysis.completed("Clearance", type.value() + " is in order", List.of(), Instant.now()));
            }
        });
        return id;
    }
}
