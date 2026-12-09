package com.nexus.support;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Enables database tests when NEXUS_TEST_DB_URL is available from the environment or the
 * local .env file (the same sources the dev profile reads). Otherwise the tests are skipped,
 * or fail when the system property {@code nexus.test.requireDb=true} is set.
 */
public class TestDatabaseCondition implements ExecutionCondition {

    static final String URL_KEY = "NEXUS_TEST_DB_URL";
    static final String REQUIRE_DB_PROPERTY = "nexus.test.requireDb";

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        String source = configurationSource();
        if (source != null) {
            return ConditionEvaluationResult.enabled(URL_KEY + " found in " + source);
        }
        String reason = URL_KEY + " not set in the environment or .env: no PostgreSQL test database configured";
        if (Boolean.getBoolean(REQUIRE_DB_PROPERTY)) {
            throw new IllegalStateException(reason + " (required because -D" + REQUIRE_DB_PROPERTY + "=true)");
        }
        return ConditionEvaluationResult.disabled(reason);
    }

    private static String configurationSource() {
        String fromEnv = System.getenv(URL_KEY);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return "environment";
        }
        Path dotEnv = Path.of(".env");
        if (Files.isRegularFile(dotEnv)) {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(dotEnv, StandardCharsets.UTF_8)) {
                properties.load(reader);
            } catch (IOException ex) {
                throw new IllegalStateException("Cannot read .env", ex);
            }
            String fromFile = properties.getProperty(URL_KEY);
            if (fromFile != null && !fromFile.isBlank()) {
                return ".env";
            }
        }
        return null;
    }
}
