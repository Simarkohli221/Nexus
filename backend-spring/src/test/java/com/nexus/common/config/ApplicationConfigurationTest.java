package com.nexus.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

/**
 * Checks application.yml values and NexusProperties binding/validation without
 * starting the web server or the database.
 */
class ApplicationConfigurationTest {

    @Configuration
    @EnableConfigurationProperties(NexusProperties.class)
    static class PropertiesOnly {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(PropertiesOnly.class);

    @Test
    void sharedConfigurationMatchesMigrationDecisions() {
        runner.run(context -> {
            var env = context.getEnvironment();
            assertThat(env.getProperty("server.port")).isEqualTo(System.getenv().getOrDefault("PORT", "5000"));
            assertThat(env.getProperty("server.servlet.context-path")).isEqualTo("/api");
            assertThat(env.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
            assertThat(env.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
            assertThat(env.getProperty("spring.flyway.enabled")).isEqualTo("true");
            assertThat(env.getProperty("spring.flyway.locations")).isEqualTo("classpath:db/migration");
            assertThat(env.getProperty("spring.servlet.multipart.max-file-size")).isEqualTo("5MB");
            assertThat(env.getProperty("spring.jackson.serialization.write-dates-as-timestamps")).isEqualTo("false");
            assertThat(env.getProperty("nexus.auth.token-ttl")).isEqualTo("1d");
        });
    }

    @Test
    void databaseCredentialsHaveNoHardcodedValues() throws Exception {
        for (String file : new String[] {"application.yml", "application-dev.yml", "application-prod.yml"}) {
            String yaml = new String(new ClassPathResource(file).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            for (String line : yaml.lines().toList()) {
                String trimmed = line.trim();
                if (trimmed.startsWith("username:") || trimmed.startsWith("password:") || trimmed.startsWith("jwt-secret:")) {
                    assertThat(trimmed).as(file + ": " + trimmed).matches("(username|password|jwt-secret): [$][{]NEXUS_[A-Z_]+:?[}]");
                }
            }
        }
    }

    @Test
    void devProfileImportsLocalEnvFileOptionally() {
        runner.run(context -> assertThat(context.getEnvironment().getProperty("spring.config.import"))
                .isEqualTo("optional:file:.env[.properties]"));
    }

    @Test
    void bindsCommaSeparatedCorsOrigins() {
        runner.withPropertyValues(
                        "nexus.cors.allowed-origins=http://localhost:5173,https://nexus.example.edu",
                        "nexus.frontend-base-url=https://nexus.example.edu")
                .run(context -> {
                    NexusProperties props = context.getBean(NexusProperties.class);
                    assertThat(props.cors().allowedOrigins())
                            .containsExactly("http://localhost:5173", "https://nexus.example.edu");
                    assertThat(props.frontendBaseUrl()).isEqualTo("https://nexus.example.edu");
                });
    }

    @Test
    void failsFastWhenCorsOriginsAreEmpty() {
        runner.withPropertyValues("nexus.cors.allowed-origins=")
                .run(context -> assertThat(context).hasFailed());
    }
}
