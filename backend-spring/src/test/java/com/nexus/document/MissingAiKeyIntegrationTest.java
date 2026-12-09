package com.nexus.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.auth.JwtService;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.support.TestDocuments;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * Without an OpenRouter key (the default test configuration) uploads still work, but every
 * analysis is marked failed and approval stays blocked: a missing key never approves.
 */
@PostgresIntegrationTest
class MissingAiKeyIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private DocumentStorage storage;

    private final List<String> createdUsers = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (String id : createdUsers) {
            jdbc.queryForList("select d.storage_key from application_documents d join applications a "
                    + "on a.id = d.application_id where a.student_id = ?", String.class, id)
                    .forEach(storage::deleteQuietly);
            jdbc.update("delete from applications where student_id = ?", id);
        }
        users.deleteAllById(createdUsers);
    }

    private String token(Role role) {
        User user = users.saveAndFlush(new User("No key " + role.value(),
                role.value() + "." + ObjectIdGenerator.generate() + "@college.edu", "$2b$10$unused", role));
        createdUsers.add(user.getId());
        return jwtService.issue(user.getId(), role);
    }

    private ResponseEntity<JsonNode> upload(String appId, String token, String type, byte[] pdf) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("type", type);
        HttpHeaders part = new HttpHeaders();
        part.setContentType(MediaType.APPLICATION_PDF);
        body.add("document", new HttpEntity<>(new ByteArrayResource(pdf) {
            @Override
            public String getFilename() {
                return type + ".pdf";
            }
        }, part));
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return rest.exchange("/applications/" + appId + "/upload", HttpMethod.POST, new HttpEntity<>(body, headers),
                JsonNode.class);
    }

    @Test
    void analysesFailAndApprovalStaysBlocked() {
        String student = token(Role.STUDENT);
        String lab = token(Role.LAB);
        HttpHeaders studentHeaders = new HttpHeaders();
        studentHeaders.setBearerAuth(student);
        String appId = rest.exchange("/applications", HttpMethod.POST, new HttpEntity<>(studentHeaders), JsonNode.class)
                .getBody().get("application").get("_id").asText();

        for (String type : List.of("id", "library", "lab")) {
            ResponseEntity<JsonNode> response = upload(appId, student, type, TestDocuments.textPdf(
                    type.toUpperCase() + " CLEARANCE DOCUMENT", "Student: Asha Rao, Roll 2023800048",
                    "Issued by the college office"));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        JsonNode app = rest.exchange("/applications", HttpMethod.GET, new HttpEntity<>(studentHeaders), JsonNode.class)
                .getBody().get(0);
        assertThat(app.get("documents")).hasSize(3).allSatisfy(d -> {
            assertThat(d.get("analysis").get("status").asText()).isEqualTo("failed");
            assertThat(d.get("analysis").get("error").asText()).isEqualTo("AI analysis is not configured");
        });
        assertThat(app.get("aiAnalysis").get("issues")).isEmpty();

        HttpHeaders labHeaders = new HttpHeaders();
        labHeaders.setBearerAuth(lab);
        ResponseEntity<JsonNode> approval = rest.exchange("/applications/" + appId + "/approve", HttpMethod.PUT,
                new HttpEntity<>(labHeaders), JsonNode.class);
        assertThat(approval.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(approval.getBody().get("message").asText())
                .isEqualTo("Document analysis is not complete: id, library, lab");
        assertThat(jdbc.queryForObject("select current_stage from applications where id = ?", String.class, appId))
                .isEqualTo("lab");
    }
}
