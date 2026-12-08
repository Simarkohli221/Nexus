package com.nexus.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.MutableClock;
import com.nexus.user.Role;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

    private static final String SECRET = "unit-test-signing-key-0123456789-abcdefghijklmn";
    private static final Instant START = Instant.parse("2026-12-08T10:00:00Z");

    private final MutableClock clock = new MutableClock(START);
    private final JwtService jwt = new JwtService(properties(SECRET), clock);
    private final String userId = ObjectIdGenerator.generate();

    static AuthProperties properties(String secret) {
        return new AuthProperties(secret, Duration.ofDays(1),
                new AuthProperties.LoginRateLimit(5, 20, Duration.ofMinutes(15)));
    }

    @Test
    void issuesTokenWithNodeCompatibleClaims() {
        String token = jwt.issue(userId, Role.HOD);
        TokenClaims claims = jwt.parse(token);

        assertThat(claims.userId()).isEqualTo(userId);
        assertThat(claims.role()).isEqualTo(Role.HOD);
        assertThat(claims.issuedAt()).isEqualTo(START);
        assertThat(claims.expiresAt()).isEqualTo(START.plus(Duration.ofDays(1)));

        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        assertThat(payload).contains("\"id\":\"" + userId + "\"", "\"role\":\"hod\"", "\"sub\":\"" + userId + "\"",
                "\"iat\":", "\"exp\":");
        String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);
        assertThat(header).contains("HS256");
    }

    @Test
    void tokenIsValidUntilOneDayThenExpires() {
        String token = jwt.issue(userId, Role.STUDENT);

        clock.advance(Duration.ofHours(23).plusMinutes(59));
        assertThat(jwt.parse(token).userId()).isEqualTo(userId);

        clock.advance(Duration.ofMinutes(2));
        assertThatThrownBy(() -> jwt.parse(token))
                .isInstanceOfSatisfying(InvalidTokenException.class, ex -> {
                    assertThat(ex.isExpired()).isTrue();
                    assertThat(ex.getMessage()).isEqualTo("Token expired");
                });
    }

    @Test
    void rejectsTamperedTokens() {
        String token = jwt.issue(userId, Role.STUDENT);
        String[] parts = token.split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"" + userId + "\",\"id\":\"" + userId + "\",\"role\":\"principal\",\"exp\":9999999999}")
                        .getBytes(StandardCharsets.UTF_8));
        assertInvalid(parts[0] + "." + forgedPayload + "." + parts[2]);
    }

    @Test
    void rejectsTokensSignedWithAnotherKey() {
        JwtService other = new JwtService(properties("another-unit-test-signing-key-9876543210-zyx"), clock);
        assertInvalid(other.issue(userId, Role.STUDENT));
    }

    @Test
    void rejectsUnsignedAndGarbageTokens() {
        String unsigned = Jwts.builder().subject(userId).claim("role", "student")
                .expiration(Date.from(START.plusSeconds(60))).compact();
        assertInvalid(unsigned);
        assertInvalid("not-a-jwt");
        assertInvalid("a.b.c");
        assertInvalid("");
        assertInvalid(null);
    }

    @Test
    void rejectsTokensWithUnknownRoleOrBadSubject() {
        var key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        String badRole = Jwts.builder().subject(userId).claim("role", "admin")
                .expiration(Date.from(START.plusSeconds(60))).signWith(key).compact();
        String badSubject = Jwts.builder().subject("not-an-object-id").claim("role", "student")
                .expiration(Date.from(START.plusSeconds(60))).signWith(key).compact();
        assertInvalid(badRole);
        assertInvalid(badSubject);
    }

    @Test
    void refusesWeakSecrets() {
        assertThatThrownBy(() -> new JwtService(properties("too-short-secret"), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    private void assertInvalid(String token) {
        assertThatThrownBy(() -> jwt.parse(token))
                .isInstanceOfSatisfying(InvalidTokenException.class, ex -> {
                    assertThat(ex.isExpired()).isFalse();
                    assertThat(ex.getMessage()).isEqualTo("Invalid token");
                });
    }
}
