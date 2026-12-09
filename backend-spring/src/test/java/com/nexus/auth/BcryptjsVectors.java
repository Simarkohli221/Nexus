package com.nexus.auth;

/**
 * Hashes produced by bcryptjs 3.0.3 (the library of the original Node backend, now removed)
 * for a test-only password, so $2a$/$2b$ hashes from that library keep verifying.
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
