package com.nexus.application;

import com.nexus.application.dto.ApplicationMessageResponse;
import com.nexus.application.dto.ApplicationResponse;
import com.nexus.application.dto.ApproveRequest;
import com.nexus.application.dto.RejectRequest;
import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/applications}: same paths, messages and status codes as the Node backend.
 * Role and stage checks are in {@link ApplicationService} so their messages match Node's.
 */
@Tag(name = "Applications")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@RestController
@RequestMapping("/applications")
@RequiredArgsConstructor
public class ApplicationController {

    private final ApplicationService service;

    @Operation(summary = "Create an application (students; at most one pending or blocked at a time)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApplicationMessageResponse create(@CurrentUser AuthenticatedUser user) {
        return new ApplicationMessageResponse("Application created successfully", service.create(user));
    }

    @Operation(summary = "Students: own applications, newest first. Staff: pending applications at their stage")
    @GetMapping
    public List<ApplicationResponse> list(@CurrentUser AuthenticatedUser user) {
        return service.list(user);
    }

    @Operation(summary = "Approve at the current stage (lab -> hod -> principal -> completed). "
            + "Returns 400 with the application when the AI check auto-rejects it")
    @PutMapping("/{id}/approve")
    public ResponseEntity<ApplicationMessageResponse> approve(@PathVariable String id,
                                                              @CurrentUser AuthenticatedUser user,
                                                              @Valid @RequestBody(required = false)
                                                              ApproveRequest request) {
        ApprovalOutcome outcome = service.approve(id, user, request == null ? null : request.comment());
        if (outcome.autoRejected()) {
            return ResponseEntity.badRequest().body(new ApplicationMessageResponse(
                    "Application rejected due to critical document issues", outcome.application()));
        }
        return ResponseEntity.ok(new ApplicationMessageResponse("Application approved successfully",
                outcome.application()));
    }

    @Operation(summary = "Reject at the current stage; the reason (or comment) is kept in the timeline")
    @PutMapping("/{id}/reject")
    public ApplicationMessageResponse reject(@PathVariable String id, @CurrentUser AuthenticatedUser user,
                                             @Valid @RequestBody(required = false) RejectRequest request) {
        String reason = null;
        if (request != null) {
            reason = request.reason() != null && !request.reason().isBlank() ? request.reason() : request.comment();
        }
        return new ApplicationMessageResponse("Application rejected successfully", service.reject(id, user, reason));
    }
}
