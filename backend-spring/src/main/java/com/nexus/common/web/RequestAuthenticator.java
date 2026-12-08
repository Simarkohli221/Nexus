package com.nexus.common.web;

/**
 * Resolves a bearer token to a user, or throws an
 * {@link com.nexus.common.exception.ApiException} with status 401.
 */
public interface RequestAuthenticator {

    AuthenticatedUser authenticate(String token);
}
