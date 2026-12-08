package com.nexus.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * End-to-end role checks with real JWTs and real accounts in PostgreSQL, against the
 * test-only controllers in com.nexus.support (picked up by component scanning in tests only).
 */
@PostgresIntegrationTest
class RoleAuthorizationIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordHasher hasher;

    @Autowired
    private JwtService jwtService;

    private final List<String> created = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        users.deleteAllById(created);
    }

    private String tokenFor(Role role) {
        User user = users.saveAndFlush(new User("Role " + role.value(),
                role.value() + "." + System.nanoTime() + "@college.edu", hasher.hash("secret123"), role));
        created.add(user.getId());
        return jwtService.issue(user.getId(), role);
    }

    private HttpStatus status(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        ResponseEntity<JsonNode> response = rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        return HttpStatus.valueOf(response.getStatusCode().value());
    }

    @Test
    void eachRoleReachesOnlyItsEndpoints() {
        String student = tokenFor(Role.STUDENT);
        String lab = tokenFor(Role.LAB);
        String hod = tokenFor(Role.HOD);
        String principal = tokenFor(Role.PRINCIPAL);

        assertThat(status("/test-auth/lab", lab)).isEqualTo(HttpStatus.OK);
        assertThat(status("/test-auth/lab", student)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status("/test-auth/lab", principal)).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(status("/test-auth/staff", hod)).isEqualTo(HttpStatus.OK);
        assertThat(status("/test-auth/staff", principal)).isEqualTo(HttpStatus.OK);
        assertThat(status("/test-auth/staff", student)).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(status("/test-auth/student", student)).isEqualTo(HttpStatus.OK);
        assertThat(status("/test-auth/student", hod)).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(status("/test-auth/principal-office", principal)).isEqualTo(HttpStatus.OK);
        assertThat(status("/test-auth/principal-office", hod)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status("/test-auth/principal-office/shared", hod)).isEqualTo(HttpStatus.OK);

        assertThat(status("/test-auth/lab", null)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(status("/test-auth/public", null)).isEqualTo(HttpStatus.OK);
    }

    @Test
    void roleIsTakenFromTheDatabaseNotTheToken() {
        String token = tokenFor(Role.LAB);
        User user = users.findById(created.get(0)).orElseThrow();
        user.setRole(Role.STUDENT);
        users.saveAndFlush(user);

        assertThat(status("/test-auth/lab", token)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status("/test-auth/student", token)).isEqualTo(HttpStatus.OK);
    }
}
