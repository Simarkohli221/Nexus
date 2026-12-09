package com.nexus.common.web;

import com.nexus.user.Role;

/**
 * The caller of the current request, resolved from its bearer token.
 */
public record AuthenticatedUser(String id, String name, String email, Role role) {

    public boolean hasRole(Role candidate) {
        return role == candidate;
    }
}
