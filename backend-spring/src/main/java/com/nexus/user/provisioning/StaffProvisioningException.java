package com.nexus.user.provisioning;

/**
 * A staff account could not be created. The message never contains a password.
 */
public class StaffProvisioningException extends RuntimeException {

    public StaffProvisioningException(String message) {
        super(message);
    }
}
