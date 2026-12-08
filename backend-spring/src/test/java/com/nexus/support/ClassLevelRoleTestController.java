package com.nexus.support;

import com.nexus.common.web.RequireRole;
import com.nexus.user.Role;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Class-level @RequireRole, overridden on one method. */
@RestController
@RequestMapping("/test-auth/principal-office")
@RequireRole(Role.PRINCIPAL)
public class ClassLevelRoleTestController {

    @GetMapping
    public Map<String, String> principalOnly() {
        return Map.of("access", "principal");
    }

    @RequireRole({Role.PRINCIPAL, Role.HOD})
    @GetMapping("/shared")
    public Map<String, String> principalOrHod() {
        return Map.of("access", "principal-or-hod");
    }
}
