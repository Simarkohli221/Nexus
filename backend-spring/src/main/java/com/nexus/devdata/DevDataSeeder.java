package com.nexus.devdata;

import com.nexus.application.ApplicationRepository;
import com.nexus.application.ApplicationService;
import com.nexus.application.ApprovalOutcome;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.DocumentAnalysis;
import com.nexus.application.entity.DocumentType;
import com.nexus.auth.AuthService;
import com.nexus.auth.dto.RegisterRequest;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.document.DocumentStorage;
import com.nexus.dues.DuesRepository;
import com.nexus.dues.DuesService;
import com.nexus.dues.SetDuesRequest;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import com.nexus.user.provisioning.StaffProvisioningService;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.openpdf.text.Document;
import org.openpdf.text.Paragraph;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Development-only sample data: one account per role plus students in every workflow state.
 * Started with {@code --nexus.dev-seed=true} (see scripts/seed-dev.ps1); the application then
 * runs without a web server, seeds and exits. Refuses to run unless the "dev" profile is
 * active and "prod" is not. The shared password is read from NEXUS_DEV_SEED_PASSWORD and is
 * never logged. Idempotent: existing accounts are left untouched and a student that already
 * has an application is skipped.
 *
 * <p>Documents are small generated PDFs stored in private storage, with a recorded
 * "seeded" analysis so the data does not depend on OCR or the AI provider. Every workflow
 * step (create, approve, reject, dues) goes through the real services and their rules.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = DevDataSeeder.ENABLE_PROPERTY, havingValue = "true")
public class DevDataSeeder implements ApplicationRunner {

    public static final String ENABLE_PROPERTY = "nexus.dev-seed";
    public static final String PASSWORD_VARIABLE = "NEXUS_DEV_SEED_PASSWORD";
    public static final String DOMAIN = "nexus.dev";

    /** Target state of a seeded student. */
    enum Scenario { NOT_STARTED, NO_DOCUMENTS, AT_LAB, AT_HOD, AT_PRINCIPAL, APPROVED, REJECTED }

    private record SeedStudent(String key, String name, Scenario scenario, BigDecimal library, BigDecimal lab,
                               BigDecimal fees) {
    }

    private static final List<SeedStudent> STUDENTS = List.of(
            new SeedStudent("aarav", "Aarav Sharma", Scenario.NOT_STARTED, amount(250), amount(0), amount(1200)),
            new SeedStudent("diya", "Diya Patel", Scenario.NO_DOCUMENTS, amount(0), amount(0), amount(0)),
            new SeedStudent("kabir", "Kabir Singh", Scenario.AT_LAB, amount(0), amount(0), amount(0)),
            new SeedStudent("meera", "Meera Iyer", Scenario.AT_HOD, amount(0), amount(0), amount(0)),
            new SeedStudent("rohan", "Rohan Gupta", Scenario.AT_PRINCIPAL, amount(0), amount(0), amount(0)),
            new SeedStudent("ananya", "Ananya Reddy", Scenario.APPROVED, amount(0), amount(0), amount(0)),
            new SeedStudent("vikram", "Vikram Nair", Scenario.REJECTED, amount(0), amount(150), amount(0)));

    private static final Map<Role, String> STAFF = Map.of(
            Role.LAB, "Lab In-charge", Role.HOD, "Head of Department", Role.PRINCIPAL, "Principal");

    private final Environment environment;
    private final StaffProvisioningService staffProvisioning;
    private final AuthService authService;
    private final UserRepository users;
    private final ApplicationService applicationService;
    private final ApplicationRepository applications;
    private final DuesService duesService;
    private final DuesRepository dues;
    private final DocumentStorage storage;
    private final TransactionTemplate tx;
    private final Clock clock;

    public DevDataSeeder(Environment environment, StaffProvisioningService staffProvisioning, AuthService authService,
                         UserRepository users, ApplicationService applicationService,
                         ApplicationRepository applications, DuesService duesService, DuesRepository dues,
                         DocumentStorage storage, TransactionTemplate tx, Clock clock) {
        this.environment = environment;
        this.staffProvisioning = staffProvisioning;
        this.authService = authService;
        this.users = users;
        this.applicationService = applicationService;
        this.applications = applications;
        this.duesService = duesService;
        this.dues = dues;
        this.storage = storage;
        this.tx = tx;
        this.clock = clock;
    }

    /** True when the command line asks for seeding (used by main to skip the web server). */
    public static boolean isSeedRequest(String[] args) {
        return Arrays.asList(args).contains("--" + ENABLE_PROPERTY + "=true");
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<String> profiles = Arrays.asList(environment.getActiveProfiles());
        if (!profiles.contains("dev") || profiles.contains("prod")) {
            throw new IllegalStateException("Development seed data may only be created with the 'dev' profile");
        }
        String password = environment.getProperty(PASSWORD_VARIABLE);
        if (password == null || password.length() < StaffProvisioningService.MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException(PASSWORD_VARIABLE + " must be set (at least "
                    + StaffProvisioningService.MIN_PASSWORD_LENGTH + " characters)");
        }

        for (Map.Entry<Role, String> staff : STAFF.entrySet()) {
            String email = staff.getKey().value() + "@" + DOMAIN;
            if (users.existsByEmailIgnoreCase(email)) {
                log.info("Seed: {} exists, unchanged", email);
            } else {
                staffProvisioning.provision(staff.getValue(), email, staff.getKey(), password.toCharArray());
            }
        }
        AuthenticatedUser lab = actor(Role.LAB.value() + "@" + DOMAIN);
        AuthenticatedUser hod = actor(Role.HOD.value() + "@" + DOMAIN);
        AuthenticatedUser principal = actor(Role.PRINCIPAL.value() + "@" + DOMAIN);

        for (SeedStudent s : STUDENTS) {
            String email = "student." + s.key() + "@" + DOMAIN;
            if (!users.existsByEmailIgnoreCase(email)) {
                authService.registerStudent(new RegisterRequest(s.name(), email, password));
            }
            AuthenticatedUser student = actor(email);
            // Seeded once: later changes made in the app (payments, new applications) are kept.
            if (!applications.findAllForStudent(student.id()).isEmpty() || dues.findByStudentId(student.id()).isPresent()) {
                log.info("Seed: {} already seeded, skipped", email);
                continue;
            }
            duesService.set(lab, new SetDuesRequest(student.id(), s.library(), s.lab(), s.fees()));
            if (s.scenario() == Scenario.NOT_STARTED) {
                log.info("Seed: {} ({})", email, s.scenario());
                continue;
            }
            String id = applicationService.create(student).id();
            if (s.scenario() != Scenario.NO_DOCUMENTS) {
                attachDocuments(id, s.name());
            }
            switch (s.scenario()) {
                case AT_HOD -> approve(id, lab, "Lab equipment returned");
                case AT_PRINCIPAL -> {
                    approve(id, lab, "Lab equipment returned");
                    approve(id, hod, "No pending departmental work");
                }
                case APPROVED -> {
                    approve(id, lab, "Lab equipment returned");
                    approve(id, hod, "No pending departmental work");
                    approve(id, principal, "Cleared for graduation");
                }
                case REJECTED -> applicationService.reject(id, lab, "Lab manual not returned; Rs 150 lab due outstanding");
                default -> {
                    // NO_DOCUMENTS and AT_LAB stay where they are.
                }
            }
            log.info("Seed: {} ({}) application {}", email, s.scenario(), id);
        }
        log.info("Development seed complete: accounts use the domain @{} and the password from {}", DOMAIN,
                PASSWORD_VARIABLE);
    }

    private void approve(String id, AuthenticatedUser staff, String comment) {
        ApprovalOutcome outcome = applicationService.approve(id, staff, comment);
        if (outcome.autoRejected()) {
            throw new IllegalStateException("Seeded application " + id + " was auto-rejected");
        }
    }

    private void attachDocuments(String applicationId, String studentName) throws IOException {
        Map<DocumentType, String> titles = Map.of(DocumentType.ID, "Student identity card",
                DocumentType.LIBRARY, "Library no-dues receipt", DocumentType.LAB, "Lab clearance slip");
        for (DocumentType type : DocumentType.REQUIRED) {
            byte[] pdf = pdf(titles.get(type), studentName);
            String key = storage.store(new ByteArrayInputStream(pdf));
            tx.executeWithoutResult(status -> {
                Application application = applications.findByIdForUpdate(applicationId).orElseThrow();
                application.storeDocument(type, type.value() + "-document.pdf", key, "application/pdf", pdf.length,
                        clock.instant(), DocumentAnalysis.completed(titles.get(type),
                                "Seeded development document: " + titles.get(type) + " of " + studentName,
                                List.of(), clock.instant()));
            });
        }
    }

    private AuthenticatedUser actor(String email) {
        User user = users.findByEmailIgnoreCase(email).orElseThrow();
        return new AuthenticatedUser(user.getId(), user.getName(), user.getEmail(), user.getRole());
    }

    private static byte[] pdf(String title, String studentName) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document();
        PdfWriter.getInstance(document, out);
        document.open();
        document.add(new Paragraph(title));
        document.add(new Paragraph("Student: " + studentName));
        document.add(new Paragraph("Development sample document generated by the NEXUS seed."));
        document.close();
        return out.toByteArray();
    }

    private static BigDecimal amount(long rupees) {
        return BigDecimal.valueOf(rupees).setScale(2);
    }
}
