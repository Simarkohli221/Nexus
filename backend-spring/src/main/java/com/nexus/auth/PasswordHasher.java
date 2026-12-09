package com.nexus.auth;

import at.favre.lib.crypto.bcrypt.BCrypt;
import at.favre.lib.crypto.bcrypt.LongPasswordStrategies;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * bcrypt hashing compatible with the Node backend (bcryptjs 3.x: {@code $2b$}, cost 10).
 *
 * <p>Verification accepts {@code $2a$}, {@code $2b$} and {@code $2y$} hashes. Like bcryptjs,
 * only the first 72 bytes of a password take part in verification. New passwords longer
 * than 72 bytes are rejected instead of being silently truncated.
 */
@Component
public class PasswordHasher {

    public static final int COST = 10;
    public static final int MAX_PASSWORD_BYTES = 72;

    private static final BCrypt.Verifyer VERIFYER =
            BCrypt.verifyer(BCrypt.Version.VERSION_2B, LongPasswordStrategies.truncate(BCrypt.Version.VERSION_2B));

    private final BCrypt.Hasher hasher =
            BCrypt.with(BCrypt.Version.VERSION_2B, LongPasswordStrategies.strict(BCrypt.Version.VERSION_2B));

    /** A real hash of a random value, verified against when an email is unknown (equal timing). */
    private final String dummyHash = hash(UUID.randomUUID().toString());

    public String hash(String rawPassword) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new IllegalArgumentException("Password must not be empty");
        }
        if (exceedsMaxLength(rawPassword)) {
            throw new IllegalArgumentException("Password must be at most " + MAX_PASSWORD_BYTES + " bytes");
        }
        return hasher.hashToString(COST, rawPassword.toCharArray());
    }

    /** True when the password matches; false for a wrong password or an unusable hash. */
    public boolean matches(String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null || !storedHash.startsWith("$2")) {
            return false;
        }
        byte[] password = truncate(rawPassword.getBytes(StandardCharsets.UTF_8));
        try {
            return VERIFYER.verify(password, storedHash.getBytes(StandardCharsets.UTF_8)).verified;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /** Spends the same time as a real check; always false. */
    public boolean matchesDummy(String rawPassword) {
        matches(rawPassword == null ? "" : rawPassword, dummyHash);
        return false;
    }

    public static boolean exceedsMaxLength(String rawPassword) {
        return rawPassword != null && rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }

    /**
     * bcryptjs uses at most the first 72 password bytes (its NUL terminator is dropped once the
     * password reaches 72 bytes). Verified against real bcryptjs hashes: passing exactly the
     * first 72 bytes reproduces bcryptjs's result for longer passwords.
     */
    private static byte[] truncate(byte[] password) {
        if (password.length <= MAX_PASSWORD_BYTES) {
            return password;
        }
        byte[] cut = new byte[MAX_PASSWORD_BYTES];
        System.arraycopy(password, 0, cut, 0, MAX_PASSWORD_BYTES);
        return cut;
    }
}
