package com.nexus.auth;

import com.nexus.auth.dto.CurrentUserResponse;
import com.nexus.auth.dto.LoginRequest;
import com.nexus.auth.dto.LoginResponse;
import com.nexus.auth.dto.RegisterRequest;
import com.nexus.auth.dto.RegisterResponse;
import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import com.nexus.common.web.MessageResponse;
import com.nexus.common.web.PublicEndpoint;
import com.nexus.auth.dto.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/auth/*}: same paths and response fields as the Node backend.
 */
@Tag(name = "Auth")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "Register a student account (public; any role in the body is ignored)")
    @PublicEndpoint
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request) {
        UserResponse user = authService.registerStudent(request);
        return new RegisterResponse("Student registered successfully", user);
    }

    @Operation(summary = "Log in (all roles); returns a 1-day JWT")
    @PublicEndpoint
    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        return authService.login(request, httpRequest.getRemoteAddr());
    }

    @Operation(summary = "Current authenticated user", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME))
    @GetMapping("/me")
    public CurrentUserResponse me(@CurrentUser AuthenticatedUser user) {
        return new CurrentUserResponse(UserResponse.from(user));
    }

    @Operation(summary = "Log out. Tokens are stateless: the client discards its token")
    @PublicEndpoint
    @PostMapping("/logout")
    public MessageResponse logout() {
        return new MessageResponse("Logged out");
    }
}
