package com.nexus;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.common.config.NexusProperties;
import com.nexus.support.PostgresIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Loads the complete application context: datasource, Flyway migration and
 * Hibernate schema validation (ddl-auto=validate) against PostgreSQL.
 */
@PostgresIntegrationTest
class NexusApplicationContextTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private Flyway flyway;

    @Test
    void contextLoads() {
        assertThat(context.getBean(NexusProperties.class).cors().allowedOrigins()).isNotEmpty();
    }

    @Test
    void flywayAppliedAllMigrations() {
        var current = flyway.info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("4");
        assertThat(flyway.info().applied()).extracting(m -> m.getVersion().getVersion()).containsExactly("1", "2", "3", "4");
        assertThat(flyway.info().pending()).isEmpty();
    }
}
