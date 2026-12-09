package com.nexus.devdata;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.support.PostgresIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * The development seed against PostgreSQL: one account per role, students in every
 * workflow state reached through the real services, and a second run that changes nothing.
 */
@PostgresIntegrationTest
@TestPropertySource(properties = {
        DevDataSeeder.ENABLE_PROPERTY + "=true",
        DevDataSeeder.PASSWORD_VARIABLE + "=test-only-seed-password"
})
class DevDataSeederIntegrationTest {

    private static final String SEEDED = "select id from users where email like '%@" + DevDataSeeder.DOMAIN + "'";

    @Autowired
    private DevDataSeeder seeder;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void deleteSeedData() {
        jdbc.update("delete from applications where student_id in (" + SEEDED + ")");
        jdbc.update("delete from dues where student_id in (" + SEEDED + ")");
        jdbc.update("delete from users where email like '%@" + DevDataSeeder.DOMAIN + "'");
    }

    @Test
    void seedsEveryRoleAndWorkflowStateOnce() throws Exception {
        // The seeder ran when the context started.
        Map<String, String> roles = new java.util.HashMap<>();
        jdbc.query("select email, role from users where email like '%@" + DevDataSeeder.DOMAIN + "'",
                rs -> {
                    roles.put(rs.getString(1), rs.getString(2));
                });
        assertThat(roles).containsEntry("lab@nexus.dev", "lab").containsEntry("hod@nexus.dev", "hod")
                .containsEntry("principal@nexus.dev", "principal").hasSize(10);

        List<String> states = jdbc.queryForList("""
                select a.status || '/' || a.current_stage from applications a join users u on u.id = a.student_id
                where u.email like '%@nexus.dev' order by u.email""", String.class);
        assertThat(states).containsExactlyInAnyOrder("approved/completed", "pending/lab", "pending/lab",
                "pending/hod", "pending/principal", "rejected/lab");
        assertThat(jdbc.queryForObject("""
                select count(*) from application_documents d join applications a on a.id = d.application_id
                join users u on u.id = a.student_id where u.email like '%@nexus.dev' and d.analysis_status = 'completed'
                and d.storage_key is not null""", Integer.class)).isEqualTo(15);
        assertThat(jdbc.queryForObject("""
                select library_due + lab_due + fees_due from dues d join users u on u.id = d.student_id
                where u.email = 'student.aarav@nexus.dev'""", java.math.BigDecimal.class)).isEqualByComparingTo("1450");

        // A second run keeps everything, including changes made since.
        jdbc.update("update dues set library_due = 0, fees_due = 0, status = 'cleared' where student_id = "
                + "(select id from users where email = 'student.aarav@nexus.dev')");
        int applications = jdbc.queryForObject("select count(*) from applications", Integer.class);
        seeder.run(null);
        assertThat(jdbc.queryForObject("select count(*) from applications", Integer.class)).isEqualTo(applications);
        assertThat(jdbc.queryForObject("""
                select status from dues d join users u on u.id = d.student_id
                where u.email = 'student.aarav@nexus.dev'""", String.class)).isEqualTo("cleared");
    }
}
