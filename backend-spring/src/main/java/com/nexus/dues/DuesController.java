package com.nexus.dues;

import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/dues}. {@code POST /dues/set} is the Node route; {@code POST /dues} is what the
 * React client calls. Both behave the same.
 */
@Tag(name = "Dues")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@RestController
@RequestMapping("/dues")
@RequiredArgsConstructor
public class DuesController {

    private final DuesService service;

    @Operation(summary = "Set a student's dues (lab only). Omitted amounts are kept; the status follows the amounts")
    @PostMapping({"", "/set"})
    public DuesUpdateResponse set(@CurrentUser AuthenticatedUser user,
                                  @RequestBody(required = false) SetDuesRequest request) {
        return new DuesUpdateResponse("Dues updated", service.set(user, request));
    }

    @Operation(summary = "A student's dues (the student themself, or staff)")
    @GetMapping("/{studentId}")
    public DuesResponse get(@CurrentUser AuthenticatedUser user, @PathVariable String studentId) {
        return service.get(user, studentId);
    }
}
