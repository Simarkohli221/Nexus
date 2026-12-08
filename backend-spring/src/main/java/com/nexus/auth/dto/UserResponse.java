package com.nexus.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.user.Role;
import com.nexus.user.User;

/**
 * Public user representation. Carries both {@code _id} (what the React app reads, as with
 * Mongo documents) and {@code id} (what the Node register response returned).
 */
@JsonPropertyOrder({"_id", "id", "name", "email", "role"})
public record UserResponse(
        @JsonProperty("_id") String mongoId,
        String id,
        String name,
        String email,
        Role role) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getId(), user.getName(), user.getEmail(), user.getRole());
    }

    public static UserResponse from(AuthenticatedUser user) {
        return new UserResponse(user.id(), user.id(), user.name(), user.email(), user.role());
    }
}
