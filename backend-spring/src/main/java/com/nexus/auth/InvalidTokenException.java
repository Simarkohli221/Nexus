package com.nexus.auth;

/**
 * A token that is missing, malformed, wrongly signed, or expired.
 */
public class InvalidTokenException extends RuntimeException {

    private final boolean expired;

    public InvalidTokenException(String message, boolean expired) {
        super(message);
        this.expired = expired;
    }

    public boolean isExpired() {
        return expired;
    }
}
