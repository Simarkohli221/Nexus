package com.nexus.dues;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * A dues record in the field names of the Node backend.
 */
public record DuesResponse(
        @JsonProperty("_id") String id,
        String studentId,
        BigDecimal libraryDue,
        BigDecimal labDue,
        BigDecimal feesDue,
        DuesStatus status,
        Instant createdAt,
        Instant updatedAt) {

    public static DuesResponse from(Dues dues) {
        return new DuesResponse(dues.getId(), dues.getStudentId(), dues.getLibraryDue(), dues.getLabDue(),
                dues.getFeesDue(), dues.getStatus(), dues.getCreatedAt(), dues.getUpdatedAt());
    }
}
