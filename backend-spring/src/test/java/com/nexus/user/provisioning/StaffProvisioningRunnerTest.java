package com.nexus.user.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.user.Role;
import com.nexus.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.DefaultApplicationArguments;

class StaffProvisioningRunnerTest {

    private final StaffProvisioningService service = mock(StaffProvisioningService.class);

    private StaffProvisioningRunner runner() {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("passwordSource", (PasswordSource) () -> "Strong-Staff-Pass-1".toCharArray());
        ObjectProvider<PasswordSource> provider = factory.getBeanProvider(PasswordSource.class);
        return new StaffProvisioningRunner(service, provider);
    }

    @Test
    void detectsProvisioningRequests() {
        assertThat(StaffProvisioningRunner.isProvisioningRequest(
                new String[] {"--nexus.provision.staff=true", "--role=lab"})).isTrue();
        assertThat(StaffProvisioningRunner.isProvisioningRequest(new String[] {"--server.port=5000"})).isFalse();
        assertThat(StaffProvisioningRunner.isProvisioningRequest(new String[] {"--nexus.provision.staff=false"})).isFalse();
    }

    @Test
    void passesArgumentsToService() {
        when(service.provision(any(), any(), any(), any()))
                .thenReturn(new User("Lab", "lab@x.edu", "$2b$10$hash", Role.LAB));

        runner().run(new DefaultApplicationArguments("--email=lab@x.edu", "--name=Lab Incharge", "--role=LAB"));

        verify(service).provision(eq("Lab Incharge"), eq("lab@x.edu"), eq(Role.LAB), any(char[].class));
    }

    @Test
    void rejectsMissingOrInvalidArguments() {
        assertThatThrownBy(() -> runner().run(new DefaultApplicationArguments("--name=X", "--role=lab")))
                .isInstanceOf(StaffProvisioningException.class).hasMessageContaining("--email");
        assertThatThrownBy(() -> runner().run(
                new DefaultApplicationArguments("--email=a@b.edu", "--name=X", "--role=student")))
                .isInstanceOf(StaffProvisioningException.class).hasMessageContaining("lab, hod, principal");
        assertThatThrownBy(() -> runner().run(
                new DefaultApplicationArguments("--email=a@b.edu", "--email=c@d.edu", "--name=X", "--role=hod")))
                .isInstanceOf(StaffProvisioningException.class);
        verify(service, never()).provision(any(), any(), any(), any());
    }

    @Test
    void consoleSourceFailsClearlyWithoutConsoleOrEnvironment() {
        assertThatThrownBy(() -> new ConsolePasswordSource(name -> null, () -> null).obtainPassword())
                .isInstanceOf(StaffProvisioningException.class)
                .hasMessageContaining("NEXUS_STAFF_PASSWORD");
    }

    @Test
    void consoleSourceUsesEnvironmentVariableWhenSet() {
        char[] password = new ConsolePasswordSource(
                name -> name.equals("NEXUS_STAFF_PASSWORD") ? "From-Env-Password-1" : null, () -> null)
                .obtainPassword();
        assertThat(new String(password)).isEqualTo("From-Env-Password-1");
    }
}
