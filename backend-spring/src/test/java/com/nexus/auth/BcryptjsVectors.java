package com.nexus.auth;

/**
 * Hashes produced by the Node backend's own bcryptjs 3.0.3 (backend/node_modules) for a
 * test-only password, so compatibility is checked against the real library's output.
 */
final class BcryptjsVectors {

    static final String PASSWORD = "Nexus-Test-Password-1";
    /** bcryptjs.hashSync(PASSWORD, 10) - the default $2b$ format used for all Node users. */
    static final String HASH_2B = "$2b$10$f/byW3XojIl15kXd668t/uvo603SMRBuWx7M56KyHBZQ/TEiknWVy";
    /** Same password with a $2a$ salt. */
    static final String HASH_2A = "$2a$10$TXqH4UWnZVoQkZewUiPPiOa7XjxvaE76bYEsHoWrDIVyz5i6HFp/.";
    /** bcryptjs.hashSync("x".repeat(80), 10): bcryptjs only uses the first 72 bytes. */
    static final String HASH_80_X = "$2b$10$ypx6l26zhYi4udRHknOwoumpvkQyxsxX.daFKSaV9Oq9/ijdJyQyS";

    private BcryptjsVectors() {
    }
}
