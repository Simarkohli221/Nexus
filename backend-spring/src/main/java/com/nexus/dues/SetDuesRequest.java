package com.nexus.dues;

import java.math.BigDecimal;

/**
 * Body of {@code POST /api/dues} and {@code POST /api/dues/set}. Amounts left out keep their
 * current value (zero for a new record), as in the Node backend.
 */
public record SetDuesRequest(String studentId, BigDecimal libraryDue, BigDecimal labDue, BigDecimal feesDue) {
}
