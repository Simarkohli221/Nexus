package com.nexus.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Full-application test against a real PostgreSQL database.
 *
 * <p>Requires NEXUS_TEST_DB_URL, NEXUS_TEST_DB_USERNAME and NEXUS_TEST_DB_PASSWORD,
 * either as environment variables or in the local gitignored .env file (see .env.example).
 * Without them the test is reported as SKIPPED, never as passed; with
 * {@code -Dnexus.test.requireDb=true} it FAILS instead. Use a disposable database:
 * Flyway migrates it.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Tag("database")
@ExtendWith(TestDatabaseCondition.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=${NEXUS_TEST_DB_URL}",
                "spring.datasource.username=${NEXUS_TEST_DB_USERNAME:}",
                "spring.datasource.password=${NEXUS_TEST_DB_PASSWORD:}",
                // Test-only signing key, independent of the developer's NEXUS_JWT_SECRET.
                "nexus.auth.jwt-secret=" + PostgresIntegrationTest.TEST_JWT_SECRET,
                // Tests never use the developer's storage or call the real AI provider.
                "nexus.documents.storage-dir=target/test-storage/documents",
                "nexus.ai.openrouter.api-key=",
                "nexus.ai.openrouter.base-url=http://127.0.0.1:9/unused",
                // ...nor Razorpay: tests that pay point these at RazorpayStub.
                "nexus.payments.mock-enabled=false",
                "nexus.payments.razorpay.key-id=",
                "nexus.payments.razorpay.key-secret=",
                "nexus.payments.razorpay.webhook-secret=",
                "nexus.payments.razorpay.base-url=http://127.0.0.1:9/unused",
                // ...nor any real SMTP server: tests that check email point spring.mail at SmtpStub.
                "nexus.notifications.enabled=false",
                "nexus.notifications.from=",
                "nexus.notifications.reminders.enabled=false",
                "spring.mail.host=127.0.0.1",
                "spring.mail.port=9",
                "spring.mail.username=",
                "spring.mail.password=",
                "nexus.certificate.institution-name=Nexus Test Institute",
                "nexus.certificate.verification-base-url=https://nexus.example.test/verify"
        })
@ActiveProfiles("dev")
public @interface PostgresIntegrationTest {

    /** Not a real secret: only signs tokens inside the test suite. */
    String TEST_JWT_SECRET = "test-only-jwt-signing-key-0123456789-abcdefghij";
}
