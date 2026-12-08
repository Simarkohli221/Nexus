package com.nexus.payment;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, String> {

    Optional<Payment> findByOrderId(String orderId);

    /** Loads and row-locks one order until the transaction ends (serializes verifications). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.orderId = :orderId")
    Optional<Payment> findByOrderIdForUpdate(@Param("orderId") String orderId);

    /** A student's unpaid orders from one provider, newest first. */
    @Query("""
            select p from Payment p
            where p.studentId = :studentId and p.provider = :provider
              and p.status = com.nexus.payment.PaymentStatus.CREATED
            order by p.createdAt desc, p.id desc""")
    List<Payment> findOpenOrders(@Param("studentId") String studentId, @Param("provider") PaymentProvider provider);

    List<Payment> findByStudentIdOrderByCreatedAtDesc(String studentId);
}
