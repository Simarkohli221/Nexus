package com.nexus.auth;

import com.nexus.auth.dto.LoginRequest;
import com.nexus.auth.dto.LoginResponse;
import com.nexus.auth.dto.RegisterRequest;
import com.nexus.auth.dto.UserResponse;
import com.nexus.common.exception.ApiException;
import com.nexus.user.EmailNormalizer;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.util.Optional;
import com.nexus.notification.NotificationEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registration (students only) and login.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    static final String USER_EXISTS = "User already exists";
    static final String INVALID_CREDENTIALS = "Invalid credentials";

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final JwtService jwtService;
    private final LoginRateLimiter rateLimiter;
    private final ApplicationEventPublisher events;

    @Transactional
    public UserResponse registerStudent(RegisterRequest request) {
        String email = EmailNormalizer.normalize(request.email());
        if (PasswordHasher.exceedsMaxLength(request.password())) {
            throw ApiException.badRequest("password must be at most " + PasswordHasher.MAX_PASSWORD_BYTES + " bytes");
        }
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw ApiException.badRequest(USER_EXISTS);
        }
        User user = new User(request.name().trim(), email, passwordHasher.hash(request.password()), Role.STUDENT);
        try {
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent registration with the same email: the unique index decided.
            throw ApiException.badRequest(USER_EXISTS);
        }
        log.info("Registered student {}", user.getId());
        events.publishEvent(new NotificationEvent.StudentRegistered(user.getName(), user.getEmail()));
        return UserResponse.from(user);
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request, String clientIp) {
        String email = EmailNormalizer.normalize(request.email());
        rateLimiter.checkAllowed(clientIp, email);

        Optional<User> found = userRepository.findByEmailIgnoreCase(email);
        boolean valid = found.isPresent()
                ? passwordHasher.matches(request.password(), found.get().getPasswordHash())
                : passwordHasher.matchesDummy(request.password());
        if (!valid) {
            rateLimiter.recordFailure(clientIp, email);
            // Same status and message for unknown email and wrong password (no account probing).
            throw ApiException.badRequest(INVALID_CREDENTIALS);
        }

        User user = found.get();
        rateLimiter.recordSuccess(clientIp, email);
        String token = jwtService.issue(user.getId(), user.getRole());
        return new LoginResponse("Login successful", token, user.getRole(), UserResponse.from(user));
    }
}
