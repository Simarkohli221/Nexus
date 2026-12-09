package com.nexus.user.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.auth.AuthService;
import com.nexus.auth.LoginRateLimiter;
import com.nexus.auth.dto.LoginRequest;
import com.nexus.support.PostgresIntegrationTest;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.DefaultApplicationArguments;

@PostgresIntegrationTest
class StaffProvisioningIntegrationTest {

    private static final String STRONG = "Strong-Staff-Pass-1";

    @Autowired
    private StaffProvisioningService service;

    @Autowired
    private UserRepository users;

    @Autowired
    private AuthService authService;

    @Autowired
    private LoginRateLimiter rateLimiter;

    private final List<String> emails = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        emails.forEach(email -> users.findByEmailIgnoreCase(email).ifPresent(users::delete));
        rateLimiter.clear();
    }

    private String email(String local) {
        String email = local + "." + System.nanoTime() + "@college.edu";
        emails.add(email);
        return email;
    }

    @Test
    void provisionsEachStaffRoleWithHashedPassword() {
        for (Role role : new Role[] {Role.LAB, Role.HOD, Role.PRINCIPAL}) {
            String email = email(role.value());
            char[] password = STRONG.toCharArray();

            User user = service.provision(" Staff " + role.value() + " ", email.toUpperCase(), role, password);

            assertThat(user.getId()).matches("[0-9a-f]{24}");
            assertThat(user.getRole()).isEqualTo(role);
            assertThat(user.getEmail()).isEqualTo(email);
            assertThat(user.getName()).isEqualTo("Staff " + role.value());
            assertThat(user.getPasswordHash()).startsWith("$2b$10$").doesNotContain(STRONG);
            assertThat(new String(password)).as("password array wiped").isEqualTo("\0".repeat(password.length));

            assertThat(authService.login(new LoginRequest(email, STRONG), "127.0.0.1").role()).isEqualTo(role);
        }
    }

    @Test
    void refusesDuplicateEmailWithoutChangingExistingAccount() {
        String email = email("dup");
        User original = service.provision("Original", email, Role.LAB, STRONG.toCharArray());

        assertThatThrownBy(() -> service.provision("Other", email.toUpperCase(), Role.PRINCIPAL,
                "Another-Strong-Pass-2".toCharArray()))
                .isInstanceOf(StaffProvisioningException.class)
                .hasMessageContaining("already exists");

        User reloaded = users.findById(original.getId()).orElseThrow();
        assertThat(reloaded.getRole()).isEqualTo(Role.LAB);
        assertThat(reloaded.getName()).isEqualTo("Original");
        assertThat(reloaded.getPasswordHash()).isEqualTo(original.getPasswordHash());
    }

    @Test
    void refusesStudentRoleBadInputAndWeakPasswords() {
        String email = email("bad");
        assertRefused(() -> service.provision("S", email, Role.STUDENT, STRONG.toCharArray()), "Role");
        assertRefused(() -> service.provision("", email, Role.LAB, STRONG.toCharArray()), "Name");
        assertRefused(() -> service.provision("N", "not-an-email", Role.LAB, STRONG.toCharArray()), "email");
        assertRefused(() -> service.provision("N", email, Role.LAB, "short".toCharArray()), "at least 12");
        assertRefused(() -> service.provision("N", email, Role.LAB, "x".repeat(73).toCharArray()), "at most 72");
        assertRefused(() -> service.provision("N", email, Role.LAB, email.toCharArray()), "email address");
        assertThat(users.existsByEmailIgnoreCase(email)).isFalse();
    }

    @Test
    void runnerCreatesAccountFromCommandLineArguments() {
        String email = email("cli");
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("passwordSource", (PasswordSource) () -> "Cli-Strong-Pass-123".toCharArray());
        ObjectProvider<PasswordSource> provider = factory.getBeanProvider(PasswordSource.class);

        new StaffProvisioningRunner(service, provider).run(new DefaultApplicationArguments(
                "--nexus.provision.staff=true", "--email=" + email, "--name=CLI Principal", "--role=principal"));

        User user = users.findByEmailIgnoreCase(email).orElseThrow();
        assertThat(user.getRole()).isEqualTo(Role.PRINCIPAL);
        assertThat(authService.login(new LoginRequest(email, "Cli-Strong-Pass-123"), "127.0.0.2").role())
                .isEqualTo(Role.PRINCIPAL);
    }

    private static void assertRefused(ThrowingCallable call, String messagePart) {
        assertThatThrownBy(call).isInstanceOf(StaffProvisioningException.class).hasMessageContaining(messagePart);
    }
}
