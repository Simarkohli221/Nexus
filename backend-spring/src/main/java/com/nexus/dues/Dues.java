package com.nexus.dues;

import com.nexus.common.id.GeneratedObjectId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * A student's outstanding dues (table dues; MongoDB collection dues). At most one row per student.
 *
 * <p>Only what the approval gate needs is implemented here; CSV import and payments come later.
 */
@Entity
@Table(name = "dues")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Dues {

    @Id
    @GeneratedObjectId
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 24, nullable = false, updatable = false)
    private String id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "student_id", length = 24, nullable = false, updatable = false)
    private String studentId;

    @Column(name = "library_due", nullable = false, precision = 12, scale = 2)
    private BigDecimal libraryDue = BigDecimal.ZERO;

    @Column(name = "lab_due", nullable = false, precision = 12, scale = 2)
    private BigDecimal labDue = BigDecimal.ZERO;

    @Column(name = "fees_due", nullable = false, precision = 12, scale = 2)
    private BigDecimal feesDue = BigDecimal.ZERO;

    @Column(name = "status", nullable = false, length = 20)
    private DuesStatus status = DuesStatus.PENDING;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Dues(String studentId, BigDecimal libraryDue, BigDecimal labDue, BigDecimal feesDue) {
        this.studentId = studentId;
        this.libraryDue = libraryDue;
        this.labDue = labDue;
        this.feesDue = feesDue;
    }

    /** Same test as the Node approval gate: any amount above zero blocks approval. */
    public boolean hasOutstandingAmount() {
        return libraryDue.signum() > 0 || labDue.signum() > 0 || feesDue.signum() > 0;
    }
}
