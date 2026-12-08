package com.nexus.application;

import com.nexus.application.dto.ApplicationResponse;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.ApplicationStage;
import com.nexus.application.entity.ApplicationStatus;
import com.nexus.application.entity.DocumentType;
import com.nexus.application.entity.TimelineAction;
import com.nexus.application.mapper.ApplicationMapper;
import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.dues.Dues;
import com.nexus.dues.DuesRepository;
import com.nexus.dues.DuesResponse;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import com.nexus.notification.NotificationEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application creation, listing and the lab -> hod -> principal approval workflow.
 *
 * <p>Approve and reject lock the application row (SELECT ... FOR UPDATE) for the whole
 * transaction, so two reviewers acting at once are serialized: the second one sees the
 * state the first one committed and is refused if the action no longer applies.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplicationService {

    static final String ONE_ACTIVE_INDEX = "ux_applications_one_active_per_student";
    static final String DEFAULT_REJECT_REASON = "No reason provided";
    static final String AUTO_REJECT_COMMENT = "AI detected critical issues";

    private final ApplicationRepository applications;
    private final UserRepository users;
    private final DuesRepository dues;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    // --- create & list -----------------------------------------------------------------

    @Transactional
    public ApplicationResponse create(AuthenticatedUser caller) {
        if (caller.role() != Role.STUDENT) {
            throw ApiException.forbidden("Only students can create applications");
        }
        if (applications.existsByStudent_IdAndStatusIn(caller.id(), ApplicationStatus.ACTIVE)) {
            throw activeApplicationExists();
        }
        User student = users.findById(caller.id())
                .orElseThrow(() -> ApiException.unauthorized("User not found"));

        Application application = new Application(student);
        application.addTimelineEntry(Role.STUDENT.value(), TimelineAction.CREATED, "Application submitted",
                clock.instant());
        try {
            applications.saveAndFlush(application);
        } catch (DataIntegrityViolationException ex) {
            // A concurrent request created the active application between the check and the insert.
            if (violates(ex, ONE_ACTIVE_INDEX)) {
                throw activeApplicationExists();
            }
            throw ex;
        }
        log.info("Application {} created by student {}", application.getId(), caller.id());
        events.publishEvent(new NotificationEvent.ApplicationSubmitted(application.getId(), student.getName(),
                student.getEmail()));
        return ApplicationMapper.toResponse(application);
    }

    /** Students: their own applications, newest first. Staff: the pending queue of their stage. */
    @Transactional(readOnly = true)
    public List<ApplicationResponse> list(AuthenticatedUser caller) {
        List<Application> result;
        if (caller.role() == Role.STUDENT) {
            result = applications.findAllForStudent(caller.id());
        } else {
            ApplicationStage stage = ApplicationStage.reviewedBy(caller.role())
                    .orElseThrow(() -> ApiException.forbidden("Access denied"));
            result = applications.findQueue(stage, ApplicationStatus.PENDING);
        }
        return result.stream().map(ApplicationMapper::toResponse).toList();
    }

    // --- approve ----------------------------------------------------------------------

    @Transactional
    public ApprovalOutcome approve(String applicationId, AuthenticatedUser caller, String comment) {
        Role role = caller.role();
        if (!role.isStaff()) {
            throw ApiException.forbidden("You are not allowed to approve at this stage");
        }
        Application application = lockApplication(applicationId);

        if (application.getStatus() == ApplicationStatus.APPROVED) {
            throw ApiException.badRequest("Application already approved");
        }
        if (application.getStatus() == ApplicationStatus.REJECTED) {
            throw ApiException.badRequest("Application already rejected");
        }
        if (!isReviewer(application, role)) {
            throw ApiException.forbidden("You are not allowed to approve at this stage");
        }
        if (application.getStatus() != ApplicationStatus.PENDING) {
            throw ApiException.badRequest("Application is " + application.getStatus().value()
                    + " and cannot be approved");
        }

        // Gate 1: every required document is uploaded.
        Set<DocumentType> uploaded = application.getUploadedDocumentTypes();
        List<String> missing = DocumentType.REQUIRED.stream()
                .filter(type -> !uploaded.contains(type))
                .map(DocumentType::value)
                .toList();
        if (!missing.isEmpty()) {
            throw ApiException.badRequest("Missing documents: " + String.join(", ", missing));
        }

        // Gate 1b: every document has a usable OCR + AI analysis. A provider failure must
        // never let a document through unchecked.
        List<String> unsettled = application.getUnsettledAnalysisTypes().stream().map(DocumentType::value).toList();
        if (!unsettled.isEmpty()) {
            throw ApiException.badRequest("Document analysis is not complete: " + String.join(", ", unsettled));
        }

        // Gate 2: no outstanding dues. A student without a dues record has none.
        Optional<Dues> studentDues = dues.findByStudentId(application.getStudentId());
        if (studentDues.isPresent() && studentDues.get().hasOutstandingAmount()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Clear pending dues before approval",
                    Map.of("dues", DuesResponse.from(studentDues.get())));
        }

        // Gate 3: AI-reported critical issues reject the application (and that is committed).
        List<String> critical = CriticalIssueDetector.criticalIssues(application.getAiIssueTexts());
        if (!critical.isEmpty()) {
            application.setStatus(ApplicationStatus.REJECTED);
            application.addTimelineEntry(role.value(), TimelineAction.AUTO_REJECTED,
                    AUTO_REJECT_COMMENT + ": " + String.join("; ", critical), clock.instant());
            applications.flush();
            log.info("Application {} auto-rejected at stage {} by {}", application.getId(),
                    application.getCurrentStage().value(), caller.id());
            User student = application.getStudent();
            events.publishEvent(new NotificationEvent.ApplicationRejected(application.getId(), student.getName(),
                    student.getEmail(), application.getCurrentStage().value(),
                    AUTO_REJECT_COMMENT + ": " + String.join("; ", critical), true));
            return new ApprovalOutcome(true, ApplicationMapper.toResponse(application));
        }

        ApplicationStage from = application.getCurrentStage();
        ApplicationStage next = from.next();
        application.setCurrentStage(next);
        if (next == ApplicationStage.COMPLETED) {
            application.setStatus(ApplicationStatus.APPROVED);
        }
        application.addTimelineEntry(role.value(), TimelineAction.APPROVED,
                hasText(comment) ? comment.trim() : role.value() + " approved the application", clock.instant());
        applications.flush();
        log.info("Application {} approved at stage {} by {}", application.getId(), from.value(), caller.id());
        User student = application.getStudent();
        if (next == ApplicationStage.COMPLETED) {
            events.publishEvent(new NotificationEvent.ApplicationCleared(application.getId(), student.getName(),
                    student.getEmail()));
        } else {
            events.publishEvent(new NotificationEvent.StageApproved(application.getId(), student.getName(),
                    student.getEmail(), from.value(), next.value(), hasText(comment) ? comment.trim() : null));
        }
        return new ApprovalOutcome(false, ApplicationMapper.toResponse(application));
    }

    // --- reject -----------------------------------------------------------------------

    @Transactional
    public ApplicationResponse reject(String applicationId, AuthenticatedUser caller, String reason) {
        Role role = caller.role();
        if (!role.isStaff()) {
            throw ApiException.forbidden("You are not allowed to reject at this stage");
        }
        Application application = lockApplication(applicationId);

        if (application.getStatus() == ApplicationStatus.APPROVED) {
            throw ApiException.badRequest("Cannot reject an already approved application");
        }
        if (application.getStatus() == ApplicationStatus.REJECTED) {
            throw ApiException.badRequest("Application already rejected");
        }
        if (!isReviewer(application, role)) {
            throw ApiException.forbidden("You are not allowed to reject at this stage");
        }

        // The stage is kept, so the history shows where the application was rejected.
        application.setStatus(ApplicationStatus.REJECTED);
        application.addTimelineEntry(role.value(), TimelineAction.REJECTED,
                hasText(reason) ? reason.trim() : DEFAULT_REJECT_REASON, clock.instant());
        applications.flush();
        log.info("Application {} rejected at stage {} by {}", application.getId(),
                application.getCurrentStage().value(), caller.id());
        User student = application.getStudent();
        events.publishEvent(new NotificationEvent.ApplicationRejected(application.getId(), student.getName(),
                student.getEmail(), application.getCurrentStage().value(),
                hasText(reason) ? reason.trim() : DEFAULT_REJECT_REASON, false));
        return ApplicationMapper.toResponse(application);
    }

    // --- helpers ----------------------------------------------------------------------

    private Application lockApplication(String rawId) {
        String id = rawId == null ? "" : rawId.trim().toLowerCase(Locale.ROOT);
        if (!ObjectIdGenerator.isValid(id)) {
            throw ApiException.badRequest("Invalid application id");
        }
        return applications.findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Application not found"));
    }

    private static boolean isReviewer(Application application, Role role) {
        return application.getCurrentStage().reviewer().filter(r -> r == role).isPresent();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static ApiException activeApplicationExists() {
        return ApiException.badRequest("You already have an active application");
    }

    private static boolean violates(DataIntegrityViolationException ex, String constraint) {
        String detail = ex.getMostSpecificCause().getMessage();
        return detail != null && detail.contains(constraint);
    }
}
