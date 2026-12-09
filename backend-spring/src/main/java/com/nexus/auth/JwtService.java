package com.nexus.auth;

import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.user.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Issues and validates HS256 JWTs.
 *
 * <p>Payload keeps the Node backend's claims ({@code id}, {@code role}, {@code iat}, {@code exp})
 * and adds the standard {@code sub}. Lifetime: {@code nexus.auth.token-ttl} (1 day).
 */
@Service
public class JwtService {

    static final String CLAIM_ID = "id";
    static final String CLAIM_ROLE = "role";
    public static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final Duration tokenTtl;
    private final Clock clock;

    public JwtService(AuthProperties properties, Clock clock) {
        byte[] secret = properties.jwtSecret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("nexus.auth.jwt-secret (NEXUS_JWT_SECRET) must be at least "
                    + MIN_SECRET_BYTES + " bytes; got " + secret.length);
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.tokenTtl = properties.tokenTtl();
        this.clock = clock;
    }

    public String issue(String userId, Role role) {
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(userId)
                .claim(CLAIM_ID, userId)
                .claim(CLAIM_ROLE, role.value())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(tokenTtl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public TokenClaims parse(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException("Invalid token", false);
        }
        Claims claims;
        try {
            claims = Jwts.parser()
                    .verifyWith(key)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException ex) {
            throw new InvalidTokenException("Token expired", true);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InvalidTokenException("Invalid token", false);
        }

        String userId = claims.getSubject() != null ? claims.getSubject() : claims.get(CLAIM_ID, String.class);
        Role role = Role.fromValue(claims.get(CLAIM_ROLE, String.class)).orElse(null);
        if (!ObjectIdGenerator.isValid(userId) || role == null || claims.getExpiration() == null) {
            throw new InvalidTokenException("Invalid token", false);
        }
        return new TokenClaims(userId, role,
                claims.getIssuedAt() == null ? null : claims.getIssuedAt().toInstant(),
                claims.getExpiration().toInstant());
    }

    public Duration tokenTtl() {
        return tokenTtl;
    }
}
