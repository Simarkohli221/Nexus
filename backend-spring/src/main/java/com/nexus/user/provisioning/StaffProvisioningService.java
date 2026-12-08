package com.nexus.user.provisioning;

import com.nexus.auth.PasswordHasher;
import com.nexus.user.EmailNormalizer;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates lab, hod and principal accounts. There is no HTTP endpoint for this: it is only
 * reachable from the command line (see {@link StaffProvisioningRunner}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StaffProvisioningService {

    public static final int MIN_PASSWORD_LENGTH = 12;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;

    /**
     * Creates a staff account. Never updates an existing account: an email already in use
     * (any role, any letter case) is an error. The password array is wiped afterwards.
     */
    @Transactional
    public User provision(String name, String email, Role role, char[] password) {
        try {
            String cleanName = name == null ? "" : name.trim();
            String cleanEmail = EmailNormalizer.normalize(email);
            if (role == null || !role.isStaff()) {
                throw new StaffProvisioningException("Role must be one of: lab, hod, principal");
            }
            if (cleanName.isEmpty() || cleanName.length() > 100) {
                throw new StaffProvisioningException("Name is required (at most 100 characters)");
            }
            if (cleanEmail == null || cleanEmail.length() > 320 || !EMAIL.matcher(cleanEmail).matches()) {
                throw new StaffProvisioningException("A valid email is required");
            }
            validatePassword(password, cleanEmail);
            if (userRepository.existsByEmailIgnoreCase(cleanEmail)) {
                throw new StaffProvisioningException("An account with email " + cleanEmail + " already exists; nothing changed");
            }

            User user = new User(cleanName, cleanEmail, passwordHasher.hash(new String(password)), role);
            try {
                userRepository.saveAndFlush(user);
            } catch (DataIntegrityViolationException ex) {
                throw new StaffProvisioningException("An account with email " + cleanEmail + " already exists; nothing changed");
            }
            log.info("Provisioned {} account {} for {}", role.value(), user.getId(), cleanEmail);
            return user;
        } finally {
            if (password != null) {
                Arrays.fill(password, '\0');
            }
        }
    }

    private static void validatePassword(char[] password, String email) {
        if (password == null || password.length < MIN_PASSWORD_LENGTH) {
            throw new StaffProvisioningException("Password must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }
        int bytes = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password)).remaining();
        if (bytes > PasswordHasher.MAX_PASSWORD_BYTES) {
            throw new StaffProvisioningException("Password must be at most " + PasswordHasher.MAX_PASSWORD_BYTES + " bytes");
        }
        if (new String(password).equalsIgnoreCase(email)) {
            throw new StaffProvisioningException("Password must not be the email address");
        }
    }
}
