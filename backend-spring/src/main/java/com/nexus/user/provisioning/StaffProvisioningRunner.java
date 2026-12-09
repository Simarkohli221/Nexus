package com.nexus.user.provisioning;

import com.nexus.user.Role;
import com.nexus.user.User;
import java.util.Arrays;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Command-line staff provisioning. Runs only when started with
 * {@code --nexus.provision.staff=true --email=... --name=... --role=lab|hod|principal};
 * the application then starts without a web server, creates the account and exits.
 * See scripts/provision-staff.ps1.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = StaffProvisioningRunner.ENABLE_PROPERTY, havingValue = "true")
public class StaffProvisioningRunner implements ApplicationRunner {

    public static final String ENABLE_PROPERTY = "nexus.provision.staff";

    private final StaffProvisioningService service;
    private final PasswordSource passwordSource;

    public StaffProvisioningRunner(StaffProvisioningService service,
                                   org.springframework.beans.factory.ObjectProvider<PasswordSource> passwordSource) {
        this.service = service;
        this.passwordSource = passwordSource.getIfAvailable(ConsolePasswordSource::new);
    }

    /** True when the command line asks for provisioning (used by main to skip the web server). */
    public static boolean isProvisioningRequest(String[] args) {
        return Arrays.asList(args).contains("--" + ENABLE_PROPERTY + "=true");
    }

    @Override
    public void run(ApplicationArguments args) {
        String email = single(args, "email");
        String name = single(args, "name");
        Role role = Role.fromValue(single(args, "role"))
                .filter(Role::isStaff)
                .orElseThrow(() -> new StaffProvisioningException("--role must be one of: lab, hod, principal"));

        User user = service.provision(name, email, role, passwordSource.obtainPassword());
        log.info("Staff account ready: {} ({}) id={}", user.getEmail(), user.getRole().value(), user.getId());
    }

    private static String single(ApplicationArguments args, String option) {
        List<String> values = args.getOptionValues(option);
        if (values == null || values.size() != 1 || values.get(0).isBlank()) {
            throw new StaffProvisioningException("Missing required option --" + option + "=...");
        }
        return values.get(0);
    }
}
