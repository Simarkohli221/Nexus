package com.nexus.auth;

import com.nexus.common.exception.ApiException;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.RequestAuthenticator;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns a bearer token into the current user. The account is re-read on every request,
 * so deleted accounts and role changes take effect immediately.
 */
@Component
@RequiredArgsConstructor
public class JwtRequestAuthenticator implements RequestAuthenticator {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    @Transactional(readOnly = true)
    public AuthenticatedUser authenticate(String token) {
        TokenClaims claims;
        try {
            claims = jwtService.parse(token);
        } catch (InvalidTokenException ex) {
            throw ApiException.unauthorized(ex.getMessage());
        }
        User user = userRepository.findById(claims.userId())
                .orElseThrow(() -> ApiException.unauthorized("Invalid token"));
        return new AuthenticatedUser(user.getId(), user.getName(), user.getEmail(), user.getRole());
    }
}
