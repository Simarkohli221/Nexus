package com.nexus.certificate;

import java.util.Arrays;
import java.util.Locale;

/** Masks personal data shown on the public verification page. */
final class Masking {

    private Masking() {
    }

    /** "Asha Rao Kumar" becomes "Asha K."; a single name is kept as is. */
    static String name(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return "";
        }
        String[] parts = Arrays.stream(fullName.trim().split("\\s+")).toArray(String[]::new);
        if (parts.length == 1) {
            return parts[0];
        }
        String last = parts[parts.length - 1];
        return parts[0] + " " + last.substring(0, last.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT) + ".";
    }

    /** "asha.rao@college.edu" becomes "as***@college.edu". */
    static String email(String email) {
        if (email == null) {
            return "";
        }
        int at = email.lastIndexOf('@');
        if (at <= 0) {
            return "***";
        }
        String local = email.substring(0, at);
        int keep = local.codePointCount(0, local.length()) > 2 ? 2 : 1;
        return local.substring(0, local.offsetByCodePoints(0, keep)) + "***" + email.substring(at);
    }
}
