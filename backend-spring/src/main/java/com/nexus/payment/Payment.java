package com.nexus.payment;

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
 * One payment order (table payments). The library/lab/fees amounts are the dues snapshot the
 * order was created for; verification subtracts exactly these from the student's dues.
 */
@Entity
@Table(name = "payments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Payment {

    @Id
    @GeneratedObjectId
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 24, nullable = false, updatable = false)
    private String id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "student_id", length = 24, nullable = false, updatable = false)
    private String studentId;

    @Column(name = "razorpay_order_id", nullable = false, length = 64, updatable = false)
    private String orderId;

    @Column(name = "razorpay_payment_id", length = 64)
    private String paymentId;

    /** Total in rupees: library + lab + fees (ck_payments_breakdown_sum). */
    @Column(name = "amount", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(name = "library_amount", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal libraryAmount;

    @Column(name = "lab_amount", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal labAmount;

    @Column(name = "fees_amount", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal feesAmount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "receipt", length = 64, updatable = false)
    private String receipt;

    @Column(name = "provider", nullable = false, length = 20, updatable = false)
    private PaymentProvider provider;

    @Column(name = "status", nullable = false, length = 20)
    private PaymentStatus status;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "refunded_at")
    private Instant refundedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Payment(String studentId, String orderId, String receipt, PaymentProvider provider, String currency,
                   BigDecimal libraryAmount, BigDecimal labAmount, BigDecimal feesAmount) {
        this.studentId = studentId;
        this.orderId = orderId;
        this.receipt = receipt;
        this.provider = provider;
        this.currency = currency;
        this.libraryAmount = libraryAmount;
        this.labAmount = labAmount;
        this.feesAmount = feesAmount;
        this.amount = libraryAmount.add(labAmount).add(feesAmount);
        this.status = PaymentStatus.CREATED;
    }

    /** Amount in the currency's smallest unit (paise), as Razorpay expects. */
    public long getAmountInSubunits() {
        return amount.movePointRight(2).longValueExact();
    }

    public boolean hasBreakdown(BigDecimal library, BigDecimal lab, BigDecimal fees) {
        return libraryAmount.compareTo(library) == 0 && labAmount.compareTo(lab) == 0
                && feesAmount.compareTo(fees) == 0;
    }

    void markPaid(String paymentId, Instant paidAt) {
        if (status != PaymentStatus.CREATED) {
            throw new IllegalStateException("Payment " + id + " is " + status.value());
        }
        this.paymentId = paymentId;
        this.paidAt = paidAt;
        this.status = PaymentStatus.PAID;
    }

    void markRefunded(Instant refundedAt) {
        if (status != PaymentStatus.PAID) {
            throw new IllegalStateException("Payment " + id + " is " + status.value());
        }
        this.refundedAt = refundedAt;
        this.status = PaymentStatus.REFUNDED;
    }
}
