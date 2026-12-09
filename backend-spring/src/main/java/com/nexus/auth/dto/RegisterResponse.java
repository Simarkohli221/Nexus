package com.nexus.auth.dto;

/** {@code {message, user}}, as in the Node backend (no token: the app sends users to /login). */
public record RegisterResponse(String message, UserResponse user) {
}
