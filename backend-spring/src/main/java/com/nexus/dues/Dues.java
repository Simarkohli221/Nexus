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
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * A student's outstanding dues (table dues; MongoDB collection dues). At most one row per student.
 *
 * <p>Amounts change only through {@link #setAmounts} and {@link #deduct}, which keep the
 * status consistent with them: {@code cleared} exactly when nothing is owed.
 */
@Entity
@Table(name = "dues")
@Getter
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
        refreshStatus();
    }

    /** Replaces all three amounts (already validated by {@link DuesAmounts}). */
    public void setAmounts(BigDecimal libraryDue, BigDecimal labDue, BigDecimal feesDue) {
        this.libraryDue = libraryDue;
        this.labDue = labDue;
        this.feesDue = feesDue;
        refreshStatus();
    }

    /** True when the three amounts are numerically equal to these (scale ignored). */
    public boolean hasAmounts(BigDecimal libraryDue, BigDecimal labDue, BigDecimal feesDue) {
        return this.libraryDue.compareTo(libraryDue) == 0 && this.labDue.compareTo(labDue) == 0
                && this.feesDue.compareTo(feesDue) == 0;
    }

    /**
     * Subtracts a payment from each component, never going below zero.
     *
     * @return true when some component was smaller than the amount paid for it
     *         (the dues were lowered after the order was created)
     */
    public boolean deduct(BigDecimal library, BigDecimal lab, BigDecimal fees) {
        boolean exceeded = libraryDue.compareTo(library) < 0 || labDue.compareTo(lab) < 0
                || feesDue.compareTo(fees) < 0;
        libraryDue = libraryDue.subtract(library).max(BigDecimal.ZERO);
        labDue = labDue.subtract(lab).max(BigDecimal.ZERO);
        feesDue = feesDue.subtract(fees).max(BigDecimal.ZERO);
        refreshStatus();
        return exceeded;
    }

    public BigDecimal getTotal() {
        return libraryDue.add(labDue).add(feesDue);
    }

    /** Same test as the Node approval gate: any amount above zero blocks approval. */
    public boolean hasOutstandingAmount() {
        return libraryDue.signum() > 0 || labDue.signum() > 0 || feesDue.signum() > 0;
    }

    private void refreshStatus() {
        status = hasOutstandingAmount() ? DuesStatus.PENDING : DuesStatus.CLEARED;
    }
}
