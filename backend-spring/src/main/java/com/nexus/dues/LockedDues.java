package com.nexus.dues;

/**
 * A student's dues row, locked for the current transaction.
 *
 * @param created true when the row did not exist before this transaction
 */
public record LockedDues(Dues dues, boolean created) {
}
