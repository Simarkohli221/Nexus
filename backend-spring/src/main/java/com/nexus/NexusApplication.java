package com.nexus;

import com.nexus.devdata.DevDataSeeder;
import com.nexus.user.provisioning.StaffProvisioningRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the NEXUS Spring Boot backend.
 * Serves the REST API on port 5000 under the /api context path, matching the Node backend.
 * With {@code --nexus.provision.staff=true} it instead creates one staff account and exits;
 * with {@code --nexus.dev-seed=true} it creates development sample data and exits.
 */
@SpringBootApplication
public class NexusApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(NexusApplication.class);
        if (StaffProvisioningRunner.isProvisioningRequest(args) || DevDataSeeder.isSeedRequest(args)) {
            application.setWebApplicationType(WebApplicationType.NONE);
            System.exit(SpringApplication.exit(application.run(args)));
        }
        application.run(args);
    }
}
