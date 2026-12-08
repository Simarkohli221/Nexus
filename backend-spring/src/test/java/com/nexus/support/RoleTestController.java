package com.nexus.support;

import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import com.nexus.common.web.PublicEndpoint;
import com.nexus.common.web.RequireRole;
import com.nexus.user.Role;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-only endpoints exercising @PublicEndpoint, @RequireRole and @CurrentUser. */
@RestController
@RequestMapping("/test-auth")
public class RoleTestController {

    @PublicEndpoint
    @GetMapping("/public")
    public Map<String, String> open() {
        return Map.of("access", "public");
    }

    @GetMapping("/any")
    public Map<String, String> anyUser(@CurrentUser AuthenticatedUser user) {
        return Map.of("id", user.id(), "role", user.role().value());
    }

    @RequireRole(Role.LAB)
    @GetMapping("/lab")
    public Map<String, String> labOnly() {
        return Map.of("access", "lab");
    }

    @RequireRole({Role.LAB, Role.HOD, Role.PRINCIPAL})
    @GetMapping("/staff")
    public Map<String, String> staffOnly() {
        return Map.of("access", "staff");
    }

    @RequireRole(Role.STUDENT)
    @GetMapping("/student")
    public Map<String, String> studentOnly() {
        return Map.of("access", "student");
    }
}
