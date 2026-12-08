package com.nexus.auth.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.nexus.user.Role;

/** {@code {message, token, role, user}}: the Node fields plus the user details the app needs. */
@JsonPropertyOrder({"message", "token", "role", "user"})
public record LoginResponse(String message, String token, Role role, UserResponse user) {
}
