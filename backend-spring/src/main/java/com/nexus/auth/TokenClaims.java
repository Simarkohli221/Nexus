package com.nexus.auth;

import com.nexus.user.Role;
import java.time.Instant;

/**
 * Verified content of a NEXUS access token.
 */
public record TokenClaims(String userId, Role role, Instant issuedAt, Instant expiresAt) {
}
