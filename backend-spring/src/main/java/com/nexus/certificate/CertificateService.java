package com.nexus.certificate;

import com.nexus.application.ApplicationRepository;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.ApplicationStatus;
import com.nexus.application.entity.ApplicationTimelineEntry;
import com.nexus.application.entity.TimelineAction;
import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.user.Role;
import com.nexus.user.User;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * No Dues certificates (for fully approved applications) and their public verification.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CertificateService {

    private final ApplicationRepository applications;
    private final CertificatePdfGenerator generator;
    private final CertificateProperties properties;
    private final Clock clock;

    /** The certificate PDF. The owner and staff may download it, once the application is approved. */
    @Transactional(readOnly = true)
    public byte[] generate(String rawId, AuthenticatedUser caller) {
        String id = normalize(rawId);
        if (!ObjectIdGenerator.isValid(id)) {
            throw ApiException.badRequest("Invalid application id");
        }
        Application application = applications.findById(id)
                .orElseThrow(() -> ApiException.notFound("Application not found"));
        if (caller.role() == Role.STUDENT && !application.getStudentId().equals(caller.id())) {
            throw ApiException.forbidden("Not authorized to access this certificate");
        }
        if (application.getStatus() != ApplicationStatus.APPROVED) {
            throw ApiException.badRequest("Certificate can only be generated after final approval");
        }
        User student = application.getStudent();
        CertificateData data = new CertificateData(application.getId(), student.getName(), student.getEmail(),
                application.getStatus().value(), approvedAt(application), clock.instant(), approvals(application),
                properties.verificationUrl(application.getId()));
        byte[] pdf = generator.render(data);
        log.info("Certificate for application {} generated for {}", application.getId(), caller.id());
        return pdf;
    }

    /** Public check of a certificate id (from its QR code). Personal data is masked. */
    @Transactional(readOnly = true)
    public VerificationResponse verify(String rawId) {
        String id = normalize(rawId);
        Optional<Application> found = ObjectIdGenerator.isValid(id) ? applications.findById(id) : Optional.empty();
        Application application = found.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "Certificate not found", Map.of("valid", false)));
        if (application.getStatus() != ApplicationStatus.APPROVED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Certificate not valid", Map.of("valid", false));
        }
        User student = application.getStudent();
        return new VerificationResponse(true, Masking.name(student.getName()), Masking.email(student.getEmail()),
                application.getId(), application.getStatus().value(), approvedAt(application),
                properties.institutionName());
    }

    /** The final (principal) approval; the last update if the timeline has none. */
    private static Instant approvedAt(Application application) {
        Instant at = null;
        for (ApplicationTimelineEntry entry : application.getTimeline()) {
            if (TimelineAction.APPROVED.equals(entry.getAction()) && Role.PRINCIPAL.value().equals(entry.getRole())) {
                at = entry.getOccurredAt();
            }
        }
        return at != null ? at : application.getUpdatedAt();
    }

    private static List<CertificateData.Approval> approvals(Application application) {
        return application.getTimeline().stream()
                .filter(e -> TimelineAction.APPROVED.equals(e.getAction()))
                .map(e -> new CertificateData.Approval(e.getRole(), e.getOccurredAt()))
                .toList();
    }

    private static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }
}
