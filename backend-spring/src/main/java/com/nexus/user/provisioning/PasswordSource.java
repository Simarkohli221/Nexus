package com.nexus.user.provisioning;

/**
 * Where the provisioning command gets the new account's password from.
 */
@FunctionalInterface
public interface PasswordSource {

    /** Returns a fresh array the caller may wipe. Throws StaffProvisioningException when unavailable. */
    char[] obtainPassword();
}
