package com.nexus.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies the business rules enforced by V1__init.sql. Statements run in
 * auto-commit mode (a failed statement would abort a shared transaction in
 * PostgreSQL); every row created here is deleted after each test.
 */
@PostgresIntegrationTest
class SchemaConstraintsIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> createdUsers = new ArrayList<>();
    private final String runId = ObjectIdGenerator.generate();

    @AfterEach
    void cleanUp() {
        for (String userId : createdUsers) {
            jdbc.update("delete from payments where student_id = ?", userId);
            jdbc.update("delete from dues where student_id = ?", userId);
            jdbc.update("delete from applications where student_id = ?", userId);
            jdbc.update("delete from users where id = ?", userId);
        }
        createdUsers.clear();
    }

    @Test
    void allTablesExist() {
        List<String> tables = jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = current_schema()",
                String.class);
        assertThat(tables).contains("users", "applications", "application_documents",
                "application_timeline", "application_ai_issues", "dues", "payments");
    }

    @Test
    void rejectsUnknownRole() {
        assertThatThrownBy(() -> insertUser("x@college.edu", "admin"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsNonObjectIdIdentifiers() {
        assertThatThrownBy(() -> jdbc.update(
                "insert into users (id, name, email, password_hash) values ('not-an-object-id-000000', 'A', 'a@b.c', 'h')"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void emailIsUniqueIgnoringCase() {
        insertUser("Student@College.edu", "student");
        assertThatThrownBy(() -> insertUser("STUDENT@college.EDU", "student"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void onlyOneActiveApplicationPerStudent() {
        String student = insertUser("one@college.edu", "student");
        insertApplication(student, "rejected", "lab");
        insertApplication(student, "pending", "lab");

        assertThatThrownBy(() -> insertApplication(student, "blocked", "hod"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void approvedIfAndOnlyIfCompleted() {
        String student = insertUser("two@college.edu", "student");
        assertThatThrownBy(() -> insertApplication(student, "approved", "principal"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertApplication(student, "pending", "completed"))
                .isInstanceOf(DataIntegrityViolationException.class);
        insertApplication(student, "approved", "completed");
    }

    @Test
    void oneDocumentPerTypeAndCascadeDelete() {
        String student = insertUser("three@college.edu", "student");
        String app = insertApplication(student, "pending", "lab");
        insertDocument(app, "id");
        assertThatThrownBy(() -> insertDocument(app, "id"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertDocument(app, "passport"))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("insert into application_timeline (id, application_id, role, action) values (?, ?, 'student', 'created')",
                ObjectIdGenerator.generate(), app);
        jdbc.update("insert into application_ai_issues (application_id, position, issue) values (?, 0, 'low OCR quality')", app);

        jdbc.update("delete from applications where id = ?", app);
        assertThat(count("application_documents", app)).isZero();
        assertThat(count("application_timeline", app)).isZero();
        assertThat(count("application_ai_issues", app)).isZero();
    }

    @Test
    void duesRules() {
        String student = insertUser("four@college.edu", "student");
        assertThatThrownBy(() -> insertDues(student, "100.00", "cleared"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertDues(student, "-1.00", "pending"))
                .isInstanceOf(DataIntegrityViolationException.class);

        insertDues(student, "100.50", "pending");
        BigDecimal stored = jdbc.queryForObject("select library_due from dues where student_id = ?", BigDecimal.class, student);
        assertThat(stored).isEqualByComparingTo("100.50");

        assertThatThrownBy(() -> insertDues(student, "0", "cleared"))
                .as("one dues row per student")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void paymentRules() {
        String student = insertUser("five@college.edu", "student");
        assertThatThrownBy(() -> jdbc.update(
                "insert into payments (id, student_id, razorpay_order_id, amount, status) values (?, ?, 'order_1', 10, 'paid')",
                ObjectIdGenerator.generate(), student))
                .as("paid requires payment id and paid_at")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "insert into payments (id, student_id, razorpay_order_id, amount) values (?, ?, 'order_2', 0)",
                ObjectIdGenerator.generate(), student))
                .isInstanceOf(DataIntegrityViolationException.class);

        String insertWithBreakdown = "insert into payments (id, student_id, razorpay_order_id, amount, "
                + "library_amount, lab_amount, fees_amount, provider) values (?, ?, ?, ?, ?, ?, ?, ?)";
        jdbc.update(insertWithBreakdown, ObjectIdGenerator.generate(), student, "order_3",
                new BigDecimal("600"), new BigDecimal("100"), new BigDecimal("200"), new BigDecimal("300"), "razorpay");
        assertThatThrownBy(() -> jdbc.update(insertWithBreakdown, ObjectIdGenerator.generate(), student, "order_3",
                new BigDecimal("600"), new BigDecimal("100"), new BigDecimal("200"), new BigDecimal("300"), "razorpay"))
                .as("order ids are unique")
                .isInstanceOf(DataIntegrityViolationException.class);

        // V3: the breakdown must add up to the amount, be non-negative, and name a known provider.
        assertThatThrownBy(() -> jdbc.update(
                "insert into payments (id, student_id, razorpay_order_id, amount) values (?, ?, 'order_4', 600)",
                ObjectIdGenerator.generate(), student))
                .as("amount without breakdown")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insertWithBreakdown, ObjectIdGenerator.generate(), student, "order_5",
                new BigDecimal("600"), new BigDecimal("700"), new BigDecimal("-100"), BigDecimal.ZERO, "razorpay"))
                .as("negative component")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insertWithBreakdown, ObjectIdGenerator.generate(), student, "order_6",
                new BigDecimal("600"), new BigDecimal("600"), BigDecimal.ZERO, BigDecimal.ZERO, "paypal"))
                .as("unknown provider")
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update(insertWithBreakdown, ObjectIdGenerator.generate(), student, "order_mock7",
                new BigDecimal("50"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("50"), "mock");
    }

    private String insertUser(String email, String role) {
        String id = ObjectIdGenerator.generate();
        jdbc.update("insert into users (id, name, email, password_hash, role) values (?, 'Test User', ?, '$2b$10$hash', ?)",
                id, runId + "-" + email, role);
        createdUsers.add(id);
        return id;
    }

    private String insertApplication(String studentId, String status, String stage) {
        String id = ObjectIdGenerator.generate();
        jdbc.update("insert into applications (id, student_id, status, current_stage) values (?, ?, ?, ?)",
                id, studentId, status, stage);
        return id;
    }

    private void insertDocument(String applicationId, String type) {
        jdbc.update("insert into application_documents (application_id, type, name, url) values (?, ?, 'f.pdf', 'uploads/f.pdf')",
                applicationId, type);
    }

    private void insertDues(String studentId, String libraryDue, String status) {
        jdbc.update("insert into dues (id, student_id, library_due, status) values (?, ?, ?, ?)",
                ObjectIdGenerator.generate(), studentId, new BigDecimal(libraryDue), status);
    }

    private int count(String table, String applicationId) {
        Integer n = jdbc.queryForObject("select count(*) from " + table + " where application_id = ?", Integer.class, applicationId);
        return n == null ? 0 : n;
    }
}
