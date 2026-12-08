package com.nexus.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nexus.user.User;

/**
 * The populated {@code studentId} of an application: {@code {_id, name, email}}.
 */
public record StudentSummary(@JsonProperty("_id") String id, String name, String email) {

    public static StudentSummary from(User user) {
        return new StudentSummary(user.getId(), user.getName(), user.getEmail());
    }
}
