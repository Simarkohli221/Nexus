package com.nexus.user.provisioning;

import java.io.Console;
import java.util.Arrays;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Reads the password from the NEXUS_STAFF_PASSWORD environment variable if set, otherwise
 * prompts twice on the console with hidden input. The password is never echoed or logged.
 */
public class ConsolePasswordSource implements PasswordSource {

    static final String ENV_VARIABLE = "NEXUS_STAFF_PASSWORD";

    private final Function<String, String> environment;
    private final Supplier<Console> consoleSupplier;

    public ConsolePasswordSource() {
        this(System::getenv, System::console);
    }

    ConsolePasswordSource(Function<String, String> environment, Supplier<Console> consoleSupplier) {
        this.environment = environment;
        this.consoleSupplier = consoleSupplier;
    }

    @Override
    public char[] obtainPassword() {
        String fromEnv = environment.apply(ENV_VARIABLE);
        if (fromEnv != null && !fromEnv.isEmpty()) {
            return fromEnv.toCharArray();
        }
        Console console = consoleSupplier.get();
        if (console == null) {
            throw new StaffProvisioningException(
                    "No interactive console: run from a terminal or set " + ENV_VARIABLE);
        }
        char[] first = console.readPassword("New staff password (min %d characters): ",
                StaffProvisioningService.MIN_PASSWORD_LENGTH);
        char[] second = console.readPassword("Repeat password: ");
        try {
            if (first == null || second == null || !Arrays.equals(first, second)) {
                throw new StaffProvisioningException("Passwords did not match; nothing changed");
            }
            return first.clone();
        } finally {
            if (first != null) {
                Arrays.fill(first, '\0');
            }
            if (second != null) {
                Arrays.fill(second, '\0');
            }
        }
    }
}
