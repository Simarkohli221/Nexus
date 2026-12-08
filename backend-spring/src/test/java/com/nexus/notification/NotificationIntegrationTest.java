package com.nexus.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.ApiTestSupport;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.support.SmtpStub;
import com.nexus.user.Role;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Notification emails and pending-application reminders, end to end: real HTTP requests,
 * real PostgreSQL, the real JavaMailSender. Only the SMTP server is replaced, by
 * {@link SmtpStub}.
 */
@PostgresIntegrationTest
class NotificationIntegrationTest extends ApiTestSupport {

    private static final SmtpStub SMTP = new SmtpStub();
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String FROM = "nexus-notifications@example.test";

    @DynamicPropertySource
    static void mail(DynamicPropertyRegistry registry) {
        registry.add("spring.mail.host", () -> "127.0.0.1");
        registry.add("spring.mail.port", SMTP::port);
        registry.add("spring.mail.properties.mail.smtp.starttls.enable", () -> "false");
        // The local stub has no AUTH extension (the real server's credentials are not used in tests).
        registry.add("spring.mail.properties.mail.smtp.auth", () -> "false");
        registry.add("nexus.notifications.enabled", () -> "true");
        registry.add("nexus.notifications.from", () -> FROM);
        registry.add("nexus.notifications.reminders.min-idle", () -> "2d");
        registry.add("nexus.notifications.reminders.interval", () -> "3d");
    }

    @AfterAll
    static void stopSmtp() {
        SMTP.close();
    }

    @Autowired
    private ReminderService reminders;

    private Actor student;
    private Actor lab;
    private Actor hod;
    private Actor principal;

    @BeforeEach
    void setUp() {
        SMTP.reset();
        student = actor("Asha Student", Role.STUDENT);
        lab = actor("Lab One", Role.LAB);
        hod = actor("Hod", Role.HOD);
        principal = actor("Principal", Role.PRINCIPAL);
    }

    private SmtpStub.Message awaitMail(String to, String subject) {
        return SMTP.await(m -> m.recipients().contains(to) && m.subject().equals(subject), WAIT);
    }

    private ResponseEntity<JsonNode> approve(String id, Actor reviewer) {
        return call(HttpMethod.PUT, "/applications/" + id + "/approve", reviewer, null);
    }

    @Nested
    class WorkflowEmails {

        private String registeredEmail;

        @AfterEach
        void deleteRegistered() {
            if (registeredEmail != null) {
                jdbc.update("delete from users where lower(email) = lower(?)", registeredEmail);
            }
        }

        @Test
        void registrationSendsAWelcomeEmail() {
            registeredEmail = "new." + ObjectIdGenerator.generate() + "@college.edu";
            ResponseEntity<JsonNode> response = call(HttpMethod.POST, "/auth/register", null,
                    Map.of("name", "Neha New", "email", registeredEmail, "password", "secret123"));
            assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();

            SmtpStub.Message mail = awaitMail(registeredEmail, "Welcome to NEXUS Clearance");
            assertThat(mail.data()).contains("From: " + FROM);
            assertThat(mail.body()).contains("Hello Neha New", "student account has been created");
        }

        @Test
        void everyWorkflowStepIsAnnouncedToTheStudent() {
            String id = pendingApplication(student);
            assertThat(awaitMail(student.email(), "Application submitted").body()).contains(id);

            assertThat(call(HttpMethod.PUT, "/applications/" + id + "/approve", lab,
                    Map.of("comment", "Lab records are complete")).getStatusCode()).isEqualTo(HttpStatus.OK);
            SmtpStub.Message labMail = awaitMail(student.email(), "Application approved by the lab");
            assertThat(labMail.body()).contains(id, "now with the Head of Department",
                    "Reviewer's comment: Lab records are complete");

            approve(id, hod);
            assertThat(awaitMail(student.email(), "Application approved by the Head of Department").body())
                    .contains("now with the Principal");

            approve(id, principal);
            assertThat(awaitMail(student.email(), "No Dues clearance approved").body())
                    .contains(id, "final approval", "certificate");

            // Exactly one email per step; nothing went to staff.
            assertThat(SMTP.messagesTo(student.email())).hasSize(4);
            assertThat(SMTP.messagesTo(lab.email())).isEmpty();
        }

        @Test
        void rejectionCarriesTheReviewersReason() {
            String id = pendingApplication(student);
            call(HttpMethod.PUT, "/applications/" + id + "/reject", lab, Map.of("reason", "Library book not returned"));

            SmtpStub.Message mail = awaitMail(student.email(), "Application rejected");
            assertThat(mail.body()).contains(id, "rejected by the lab",
                    "Reason: Library book not returned");
        }

        @Test
        void aRefusedActionSendsNothing() {
            String id = pendingApplication(student);
            awaitMail(student.email(), "Application submitted");
            jdbc.update("insert into dues (id, student_id, library_due, status) values (?, ?, 10, 'pending')",
                    ObjectIdGenerator.generate(), student.id());

            assertThat(approve(id, lab).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            // A later, successful action is the barrier: its email arrives, the refused one never does.
            jdbc.update("update dues set library_due = 0, status = 'cleared' where student_id = ?", student.id());
            approve(id, lab);
            awaitMail(student.email(), "Application approved by the lab");
            assertThat(SMTP.messagesTo(student.email())).hasSize(2);
        }

        @Test
        void smtpFailuresNeverBreakTheWorkflow() {
            SMTP.refuseAll(true);
            String id = pendingApplication(student);
            long start = System.nanoTime();
            ResponseEntity<JsonNode> approved = approve(id, lab);
            assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(jdbc.queryForObject("select current_stage from applications where id = ?", String.class, id))
                    .isEqualTo("hod");
            assertThat(SMTP.messages()).isEmpty();

            SMTP.refuseAll(false);
            approve(id, hod);
            awaitMail(student.email(), "Application approved by the Head of Department");
        }
    }

    @Nested
    class Reminders {

        private void idleFor(String applicationId, Duration idle) {
            Timestamp at = Timestamp.from(Instant.now().minus(idle));
            jdbc.update("update applications set created_at = ? where id = ?", at, applicationId);
            jdbc.update("update application_timeline set occurred_at = ? where application_id = ?", at, applicationId);
        }

        private Timestamp lastReminder(String applicationId) {
            return jdbc.queryForObject("select last_reminder_at from applications where id = ?", Timestamp.class,
                    applicationId);
        }

        private List<SmtpStub.Message> remindersTo(Actor who) {
            return SMTP.messagesTo(who.email()).stream()
                    .filter(m -> m.subject().equals("Reminder: Application Pending")).toList();
        }

        @Test
        void idlePendingApplicationIsRemindedOncePerInterval() {
            String id = pendingApplication(student);
            idleFor(id, Duration.ofDays(3));

            reminders.sendDueReminders();

            List<SmtpStub.Message> sent = remindersTo(student);
            assertThat(sent).hasSize(1);
            assertThat(sent.get(0).body()).contains(id, "still pending approval", "with the lab");
            assertThat(lastReminder(id)).isNotNull();

            // The next runs within the interval send nothing more.
            reminders.sendDueReminders();
            reminders.sendDueReminders();
            assertThat(remindersTo(student)).hasSize(1);

            // Once the interval has passed, it is due again.
            jdbc.update("update applications set last_reminder_at = ? where id = ?",
                    Timestamp.from(Instant.now().minus(Duration.ofDays(4))), id);
            reminders.sendDueReminders();
            assertThat(remindersTo(student)).hasSize(2);
        }

        @Test
        void onlyGenuinelyPendingAndIdleApplicationsAreReminded() {
            Actor recent = actor("Recent Student", Role.STUDENT);
            Actor approvedStudent = actor("Approved Student", Role.STUDENT);
            Actor rejectedStudent = actor("Rejected Student", Role.STUDENT);
            Actor blockedStudent = actor("Blocked Student", Role.STUDENT);

            pendingApplication(recent);                                // activity just now
            String approvedId = approvedApplication(approvedStudent, lab, hod, principal);
            String rejectedId = pendingApplication(rejectedStudent);
            call(HttpMethod.PUT, "/applications/" + rejectedId + "/reject", lab, Map.of("reason", "x"));
            String blockedId = pendingApplication(blockedStudent);
            jdbc.update("update applications set status = 'blocked' where id = ?", blockedId);
            for (String id : List.of(approvedId, rejectedId, blockedId)) {
                idleFor(id, Duration.ofDays(10));
            }
            // A pending application with recent activity (approved by the lab an hour ago) is not idle.
            String movedId = pendingApplication(student);
            idleFor(movedId, Duration.ofDays(10));
            approve(movedId, lab);

            reminders.sendDueReminders();

            for (Actor who : List.of(student, recent, approvedStudent, rejectedStudent, blockedStudent)) {
                assertThat(remindersTo(who)).as(who.name()).isEmpty();
            }
            assertThat(lastReminder(approvedId)).isNull();
            assertThat(lastReminder(rejectedId)).isNull();
        }

        @Test
        void overlappingRunsNeverDuplicateAReminder() throws Exception {
            List<String> ids = new ArrayList<>();
            List<Actor> students = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                Actor s = actor("Overlap Student " + i, Role.STUDENT);
                students.add(s);
                String id = pendingApplication(s);
                idleFor(id, Duration.ofDays(5));
                ids.add(id);
            }
            int runs = 4;
            ExecutorService pool = Executors.newFixedThreadPool(runs);
            CountDownLatch start = new CountDownLatch(1);
            int total = 0;
            try {
                List<Future<Integer>> results = new ArrayList<>();
                for (int i = 0; i < runs; i++) {
                    results.add(pool.submit(() -> {
                        start.await();
                        return reminders.sendDueReminders();
                    }));
                }
                start.countDown();
                for (Future<Integer> result : results) {
                    total += result.get(60, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(total).isEqualTo(5);
            for (Actor s : students) {
                assertThat(remindersTo(s)).as(s.name()).hasSize(1);
            }
        }

        @Test
        void failedDeliveryIsRetriedByTheNextRun() {
            String id = pendingApplication(student);
            idleFor(id, Duration.ofDays(3));

            SMTP.refuseAll(true);
            assertThat(reminders.sendDueReminders()).isZero();
            assertThat(lastReminder(id)).as("claim undone after the SMTP failure").isNull();

            SMTP.refuseAll(false);
            assertThat(reminders.sendDueReminders()).isGreaterThanOrEqualTo(1);
            assertThat(remindersTo(student)).hasSize(1);
            assertThat(lastReminder(id).toInstant()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        }
    }
}
