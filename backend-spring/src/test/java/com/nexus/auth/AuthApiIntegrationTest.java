package com.nexus.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

/**
 * /api/auth/* over real HTTP against PostgreSQL.
 */
@PostgresIntegrationTest
class AuthApiIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LoginRateLimiter rateLimiter;

    @Autowired
    private AuthProperties authProperties;

    private final String run = ObjectIdGenerator.generate().substring(16);
    private final List<String> emails = new ArrayList<>();

    @BeforeEach
    void resetRateLimiter() {
        rateLimiter.clear();
    }

    @AfterEach
    void cleanUp() {
        emails.forEach(email -> jdbc.update("delete from users where lower(email) = lower(?)", email));
        rateLimiter.clear();
    }

    private String email(String local) {
        String email = local + "." + run + "@college.edu";
        emails.add(email);
        return email;
    }

    private ResponseEntity<JsonNode> post(String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> getWithToken(String path, String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> register(String name, String email, String password) {
        return post("/auth/register", Map.of("name", name, "email", email, "password", password));
    }

    private ResponseEntity<JsonNode> login(String email, String password) {
        return post("/auth/login", Map.of("email", email, "password", password));
    }

    // --- registration ------------------------------------------------------------------

    @Test
    void registersStudentWithNodeCompatibleResponse() {
        String email = email("asha");
        ResponseEntity<JsonNode> response = register("  Asha Rao ", email, "secret123");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = response.getBody();
        assertThat(body.get("message").asText()).isEqualTo("Student registered successfully");
        JsonNode user = body.get("user");
        assertThat(user.get("_id").asText()).matches("[0-9a-f]{24}").isEqualTo(user.get("id").asText());
        assertThat(user.get("name").asText()).isEqualTo("Asha Rao");
        assertThat(user.get("email").asText()).isEqualTo(email);
        assertThat(user.get("role").asText()).isEqualTo("student");
        assertThat(body.has("token")).isFalse();
        assertThat(user.has("password")).isFalse();
        assertThat(user.has("passwordHash")).isFalse();

        String stored = jdbc.queryForObject("select password_hash from users where id = ?", String.class,
                user.get("id").asText());
        assertThat(stored).startsWith("$2b$10$").doesNotContain("secret123");
    }

    @Test
    void registrationIgnoresRequestedRoleAndNormalizesEmail() {
        String email = email("rohan");
        ResponseEntity<JsonNode> response = post("/auth/register", Map.of(
                "name", "Rohan", "email", "  " + email.toUpperCase() + " ", "password", "secret123", "role", "principal"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().get("user").get("role").asText()).isEqualTo("student");
        assertThat(response.getBody().get("user").get("email").asText()).isEqualTo(email);
    }

    @Test
    void duplicateEmailIsRejectedIgnoringCase() {
        String email = email("dup");
        assertThat(register("First", email, "secret123").getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<JsonNode> again = register("Second", email.toUpperCase(), "secret456");
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(again.getBody().get("message").asText()).isEqualTo("User already exists");
        assertThat(jdbc.queryForObject("select count(*) from users where lower(email) = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    void invalidRegistrationsAre400WithMessage() {
        assertBadRequest(register("", email("blank"), "secret123"), "name");
        assertBadRequest(register("Name", "not-an-email", "secret123"), "email");
        assertBadRequest(register("Name", email("short"), "12345"), "password");
        assertBadRequest(register("Name", email("long"), "x".repeat(73)), "password");
        assertBadRequest(post("/auth/register", Map.of("email", email("noname"), "password", "secret123")), "name");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> malformed = rest.exchange("/auth/register", HttpMethod.POST,
                new HttpEntity<>("{not json", headers), JsonNode.class);
        assertBadRequest(malformed, "Malformed request body");
    }

    // --- login ---------------------------------------------------------------------------

    @Test
    void loginReturnsTokenRoleAndUser() {
        String email = email("login");
        String id = register("Login User", email, "secret123").getBody().get("user").get("id").asText();

        ResponseEntity<JsonNode> response = login("  " + email.toUpperCase(), "secret123");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.get("message").asText()).isEqualTo("Login successful");
        assertThat(body.get("role").asText()).isEqualTo("student");
        assertThat(body.get("token").asText()).matches("[\\w-]+\\.[\\w-]+\\.[\\w-]+");
        JsonNode user = body.get("user");
        assertThat(user.get("_id").asText()).isEqualTo(id);
        assertThat(user.get("id").asText()).isEqualTo(id);
        assertThat(user.get("name").asText()).isEqualTo("Login User");
        assertThat(user.get("email").asText()).isEqualTo(email);
        assertThat(user.get("role").asText()).isEqualTo("student");

        ResponseEntity<JsonNode> me = getWithToken("/auth/me", "Bearer " + body.get("token").asText());
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me.getBody().get("user").get("_id").asText()).isEqualTo(id);
        assertThat(me.getBody().get("user").get("email").asText()).isEqualTo(email);
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameAnswer() {
        String email = email("wrong");
        register("Wrong", email, "secret123");

        ResponseEntity<JsonNode> wrongPassword = login(email, "not-the-password");
        ResponseEntity<JsonNode> unknownEmail = login(email("nobody"), "secret123");

        for (ResponseEntity<JsonNode> response : List.of(wrongPassword, unknownEmail)) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().get("message").asText()).isEqualTo("Invalid credentials");
            assertThat(response.getBody().has("token")).isFalse();
        }
    }

    @Test
    void invalidLoginRequestsAre400() {
        assertBadRequest(post("/auth/login", Map.of("email", "", "password", "x")), "email");
        assertBadRequest(post("/auth/login", Map.of("email", email("nopw"))), "password");
    }

    @Test
    void existingBcryptjsAccountsCanLogIn() {
        // A user exactly as migrated from MongoDB: bcryptjs $2b$ hash and a mixed-case email.
        String id = ObjectIdGenerator.generate();
        String email = email("legacy");
        jdbc.update("insert into users (id, name, email, password_hash, role) values (?, ?, ?, ?, 'hod')",
                id, "Legacy HOD", email.toUpperCase(), BcryptjsVectors.HASH_2B);

        ResponseEntity<JsonNode> response = login(email, BcryptjsVectors.PASSWORD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("role").asText()).isEqualTo("hod");
        assertThat(response.getBody().get("user").get("_id").asText()).isEqualTo(id);
        assertThat(login(email, "wrong-password").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void repeatedFailuresAreRateLimited() {
        String email = email("brute");
        register("Brute", email, "secret123");

        for (int i = 0; i < authProperties.loginRateLimit().maxFailuresPerAccount(); i++) {
            assertThat(login(email, "guess-" + i).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        ResponseEntity<JsonNode> blocked = login(email, "secret123");
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(blocked.getBody().get("message").asText())
                .isEqualTo("Too many login attempts. Please try again later.");

        rateLimiter.clear();
        assertThat(login(email, "secret123").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // --- tokens on protected endpoints ---------------------------------------------------

    @Test
    void protectedEndpointRejectsMissingInvalidAndExpiredTokens() {
        String email = email("tokens");
        String id = register("Tokens", email, "secret123").getBody().get("user").get("id").asText();

        assertMessage(getWithToken("/auth/me", null), HttpStatus.UNAUTHORIZED, "No token, access denied");
        assertMessage(getWithToken("/auth/me", "Bearer not.a.jwt"), HttpStatus.UNAUTHORIZED, "Invalid token");

        JwtService yesterday = new JwtService(authProperties,
                Clock.offset(Clock.systemUTC(), Duration.ofDays(-1).minusMinutes(1)));
        assertMessage(getWithToken("/auth/me", "Bearer " + yesterday.issue(id, Role.STUDENT)),
                HttpStatus.UNAUTHORIZED, "Token expired");

        JwtService otherKey = new JwtService(
                new AuthProperties("x".repeat(40), Duration.ofDays(1), authProperties.loginRateLimit()),
                Clock.systemUTC());
        assertMessage(getWithToken("/auth/me", "Bearer " + otherKey.issue(id, Role.STUDENT)),
                HttpStatus.UNAUTHORIZED, "Invalid token");
    }

    @Test
    void tokenOfDeletedAccountIsRejected() {
        String email = email("gone");
        register("Gone", email, "secret123");
        String token = login(email, "secret123").getBody().get("token").asText();
        jdbc.update("delete from users where lower(email) = ?", email);

        assertMessage(getWithToken("/auth/me", "Bearer " + token), HttpStatus.UNAUTHORIZED, "Invalid token");
    }

    @Test
    void publicEndpointsNeedNoToken() {
        assertThat(rest.getForEntity("/health", JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rest.getForEntity("/v3/api-docs", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<JsonNode> logout = post("/auth/logout", Map.of());
        assertThat(logout.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(logout.getBody().get("message").asText()).isEqualTo("Logged out");
    }

    private static void assertBadRequest(ResponseEntity<JsonNode> response, String messagePart) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().get("message").asText()).contains(messagePart);
    }

    private static void assertMessage(ResponseEntity<JsonNode> response, HttpStatus status, String message) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody().get("message").asText()).isEqualTo(message);
    }
}
