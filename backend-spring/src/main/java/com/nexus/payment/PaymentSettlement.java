package com.nexus.payment;

import com.nexus.dues.Dues;
import com.nexus.dues.DuesRepository;
import com.nexus.dues.DuesResponse;
import com.nexus.dues.DuesService;
import java.time.Clock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies a confirmed payment to an order: the single place where dues are reduced, shared by
 * checkout verification and webhooks. Runs in its own transaction with the order row locked,
 * so however many requests or webhook deliveries confirm the same payment, the dues are
 * reduced once.
 */
@Slf4j
@Component
public class PaymentSettlement {

    public enum Result {
        /** The order was open and is now paid; the dues were reduced. */
        SETTLED,
        /** The order was already paid by this payment: nothing changed. */
        ALREADY_SETTLED,
        /** The order was already paid by a different payment (a double payment to refund manually). */
        PAID_BY_OTHER_PAYMENT,
        /** The order is refunded or failed: it can no longer be settled. */
        CLOSED,
        /** No such order. */
        UNKNOWN_ORDER
    }

    public record Outcome(Result result, Payment payment, DuesResponse dues) {
    }

    private final PaymentRepository payments;
    private final DuesRepository dues;
    private final DuesService duesService;
    private final Clock clock;
    private final TransactionTemplate tx;

    public PaymentSettlement(PaymentRepository payments, DuesRepository dues, DuesService duesService, Clock clock,
                             PlatformTransactionManager transactionManager) {
        this.payments = payments;
        this.dues = dues;
        this.duesService = duesService;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Settles {@code orderId} with {@code paymentId}, which the caller has confirmed with Razorpay. */
    public Outcome settle(String orderId, String paymentId) {
        return tx.execute(status -> {
            Payment payment = payments.findByOrderIdForUpdate(orderId).orElse(null);
            if (payment == null) {
                return new Outcome(Result.UNKNOWN_ORDER, null, null);
            }
            switch (payment.getStatus()) {
                case PAID -> {
                    Result result = paymentId.equals(payment.getPaymentId())
                            ? Result.ALREADY_SETTLED : Result.PAID_BY_OTHER_PAYMENT;
                    if (result == Result.PAID_BY_OTHER_PAYMENT) {
                        log.warn("Order {} is already paid by {}; payment {} for it needs a manual refund", orderId,
                                payment.getPaymentId(), paymentId);
                    }
                    return new Outcome(result, payment, currentDues(payment));
                }
                case REFUNDED, FAILED -> {
                    return new Outcome(Result.CLOSED, payment, currentDues(payment));
                }
                case CREATED -> {
                    // falls through to settlement below
                }
            }
            payment.markPaid(paymentId, clock.instant());
            Dues studentDues = duesService.lockOrCreate(payment.getStudentId()).dues();
            boolean exceeded = studentDues.deduct(payment.getLibraryAmount(), payment.getLabAmount(),
                    payment.getFeesAmount());
            payments.flush();
            if (exceeded) {
                log.warn("Payment {} for order {} exceeded the student's current dues (dues were lowered after "
                        + "the order was created); the excess needs a manual refund", paymentId, orderId);
            }
            log.info("Payment {} ({}) settled order {} of student {}", paymentId, payment.getProvider().value(),
                    orderId, payment.getStudentId());
            return new Outcome(Result.SETTLED, payment, DuesResponse.from(studentDues));
        });
    }

    private DuesResponse currentDues(Payment payment) {
        return dues.findByStudentId(payment.getStudentId()).map(DuesResponse::from).orElse(null);
    }
}
