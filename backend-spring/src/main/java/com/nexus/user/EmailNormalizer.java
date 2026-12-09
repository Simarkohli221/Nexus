package com.nexus.user;

import java.util.Locale;

/**
 * Canonical form of email addresses: trimmed and lowercase.
 */
public final class EmailNormalizer {

    private EmailNormalizer() {
    }

    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
