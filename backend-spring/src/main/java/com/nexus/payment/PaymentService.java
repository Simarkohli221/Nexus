package com.nexus.payment;

import com.nexus.common.exception.ApiException;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.dues.Dues;
import com.nexus.dues.DuesRepository;
import com.nexus.dues.DuesResponse;
import com.nexus.dues.DuesService;
import com.nexus.payment.PaymentDtos.CreateOrderResponse;
import com.nexus.payment.PaymentDtos.OrderView;
import com.nexus.payment.PaymentDtos.PaymentView;
import com.nexus.payment.PaymentDtos.VerifyRequest;
import com.nexus.payment.PaymentDtos.VerifyResponse;
import com.nexus.payment.RazorpayClient.RazorpayOrder;
import com.nexus.payment.RazorpayClient.RazorpayPayment;
import com.nexus.user.Role;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dues payments through Razorpay (or, in development only, simulated payments).
 *
 * <p>Nothing the browser reports is trusted. The amount comes from the student's dues, not
 * the request; on verification the checkout signature is checked, and the payment is then
 * fetched from Razorpay to confirm its order, amount, currency and captured status before
 * the dues change. Calls to Razorpay run outside database transactions; the state is
 * re-checked under row locks afterwards, so retries and concurrent requests apply a payment
 * at most once.
 */
@Slf4j
@Service
public class PaymentService {

    static final String VERIFICATION_FAILED = "Payment verification failed";
    static final String ORDER_NOT_FOUND = "Payment order not found";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final PaymentRepository payments;
    private final DuesRepository dues;
    private final DuesService duesService;
    private final RazorpayClient razorpay;
    private final PaymentProperties properties;
    private final PaymentMode mode;
    private final TransactionTemplate tx;
    private final Clock clock;

    public PaymentService(PaymentRepository payments, DuesRepository dues, DuesService duesService,
                          RazorpayClient razorpay, PaymentProperties properties, PaymentMode mode,
                          TransactionTemplate tx, Clock clock) {
        this.payments = payments;
        this.dues = dues;
        this.duesService = duesService;
        this.razorpay = razorpay;
        this.properties = properties;
        this.mode = mode;
        this.tx = tx;
        this.clock = clock;
    }

    // --- create order -------------------------------------------------------------------

    public CreateOrderResponse createOrder(AuthenticatedUser caller) {
        requireStudent(caller);
        PaymentProvider provider = mode.mock() ? PaymentProvider.MOCK : PaymentProvider.RAZORPAY;
        if (provider == PaymentProvider.RAZORPAY && !mode.razorpayConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Online payments are not configured");
        }

        // 1. Snapshot the dues; a double click reuses the open order for the same amounts.
        Snapshot snapshot = Objects.requireNonNull(tx.execute(status -> snapshot(caller.id(), provider)));
        if (snapshot.openOrder() != null) {
            return response(snapshot.openOrder());
        }

        // 2. Create the order at Razorpay, outside any transaction.
        String receipt = "rcpt_" + randomHex(12);
        long subunits = snapshot.total().movePointRight(2).longValueExact();
        String orderId;
        if (provider == PaymentProvider.MOCK) {
            orderId = "order_mock" + randomHex(8);
        } else {
            RazorpayOrder order = callRazorpay(() -> razorpay.createOrder(subunits, properties.currency(), receipt,
                    Map.of("studentId", caller.id())));
            if (order.amount() != subunits || !properties.currency().equals(order.currency())) {
                log.error("Razorpay order {} does not match the request (amount or currency)", order.id());
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Payment provider returned an unexpected order");
            }
            orderId = order.id();
        }

        // 3. Record it, unless the dues changed or another request recorded one meanwhile.
        Payment saved = Objects.requireNonNull(tx.execute(status -> {
            Dues current = dues.findByStudentIdForUpdate(caller.id())
                    .orElseThrow(() -> ApiException.badRequest("No pending dues to pay"));
            if (!current.hasAmounts(snapshot.library(), snapshot.lab(), snapshot.fees())) {
                throw ApiException.conflict("Your dues changed while the order was being created; please try again");
            }
            Payment existing = findOpenOrder(caller.id(), provider, current);
            if (existing != null) {
                return existing;
            }
            return payments.saveAndFlush(new Payment(caller.id(), orderId, receipt, provider, properties.currency(),
                    snapshot.library(), snapshot.lab(), snapshot.fees()));
        }));
        if (saved.getOrderId().equals(orderId)) {
            log.info("Payment order {} ({}) created for student {}", orderId, provider.value(), caller.id());
        }
        return response(saved);
    }

    private Snapshot snapshot(String studentId, PaymentProvider provider) {
        Dues current = dues.findByStudentIdForUpdate(studentId)
                .filter(Dues::hasOutstandingAmount)
                .orElseThrow(() -> ApiException.badRequest("No pending dues to pay"));
        return new Snapshot(current.getLibraryDue(), current.getLabDue(), current.getFeesDue(),
                current.getTotal(), findOpenOrder(studentId, provider, current));
    }

    private Payment findOpenOrder(String studentId, PaymentProvider provider, Dues current) {
        return payments.findOpenOrders(studentId, provider).stream()
                .filter(p -> p.hasBreakdown(current.getLibraryDue(), current.getLabDue(), current.getFeesDue()))
                .filter(p -> p.getCurrency().equals(properties.currency()))
                .findFirst().orElse(null);
    }

    private CreateOrderResponse response(Payment payment) {
        boolean mock = payment.getProvider() == PaymentProvider.MOCK;
        return new CreateOrderResponse("Order created", OrderView.of(payment), mock ? null : razorpay.keyId(), mock);
    }

    // --- verify -------------------------------------------------------------------------

    public VerifyResponse verify(AuthenticatedUser caller, VerifyRequest request) {
        requireStudent(caller);
        if (request == null || request.orderId() == null || request.orderId().isBlank()) {
            throw ApiException.badRequest("razorpay_order_id is required");
        }
        String orderId = request.orderId().trim();
        Payment payment = payments.findByOrderId(orderId)
                .filter(p -> p.getStudentId().equals(caller.id()))
                .orElseThrow(() -> ApiException.notFound(ORDER_NOT_FOUND));

        if (payment.getStatus() == PaymentStatus.PAID) {
            return alreadyPaid(payment, request);
        }
        if (payment.getStatus() != PaymentStatus.CREATED) {
            throw ApiException.badRequest("Payment order is no longer valid");
        }

        String paymentId = payment.getProvider() == PaymentProvider.MOCK
                ? confirmMock(payment, request)
                : confirmWithRazorpay(payment, request);

        return Objects.requireNonNull(tx.execute(status -> {
            Payment locked = payments.findByOrderIdForUpdate(orderId)
                    .orElseThrow(() -> ApiException.notFound(ORDER_NOT_FOUND));
            if (locked.getStatus() == PaymentStatus.PAID) {
                // A concurrent verification of the same order won the race.
                return alreadyPaid(locked, request);
            }
            locked.markPaid(paymentId, clock.instant());
            Dues studentDues = duesService.lockOrCreate(locked.getStudentId()).dues();
            boolean exceeded = studentDues.deduct(locked.getLibraryAmount(), locked.getLabAmount(),
                    locked.getFeesAmount());
            payments.flush();
            if (exceeded) {
                log.warn("Payment {} for order {} exceeded the student's current dues (dues were lowered after "
                        + "the order was created); the excess needs a manual refund", paymentId, orderId);
            }
            log.info("Payment {} ({}) verified for order {} of student {}", paymentId,
                    locked.getProvider().value(), orderId, locked.getStudentId());
            return new VerifyResponse("Payment successful, dues cleared", DuesResponse.from(studentDues),
                    PaymentView.of(locked));
        }));
    }

    private String confirmMock(Payment payment, VerifyRequest request) {
        if (!mode.mock() || !request.isMock()) {
            throw ApiException.badRequest(VERIFICATION_FAILED);
        }
        return "pay_mock" + randomHex(8);
    }

    private String confirmWithRazorpay(Payment payment, VerifyRequest request) {
        String paymentId = request.paymentId() == null ? null : request.paymentId().trim();
        if (request.isMock()
                || !razorpay.isValidSignature(payment.getOrderId(), paymentId, request.signature())) {
            log.warn("Rejected payment verification for order {}: invalid signature", payment.getOrderId());
            throw ApiException.badRequest(VERIFICATION_FAILED);
        }
        RazorpayPayment remote = callRazorpay(() -> razorpay.fetchPayment(paymentId));
        checkMatches(payment, remote);
        if ("authorized".equals(remote.status())) {
            remote = callRazorpay(() -> razorpay.capture(paymentId, payment.getAmountInSubunits(),
                    payment.getCurrency()));
            checkMatches(payment, remote);
        }
        if (!"captured".equals(remote.status())) {
            log.warn("Payment {} for order {} is {}, not captured", paymentId, payment.getOrderId(), remote.status());
            throw ApiException.badRequest("Payment not completed");
        }
        return paymentId;
    }

    private static void checkMatches(Payment payment, RazorpayPayment remote) {
        if (!payment.getOrderId().equals(remote.orderId())
                || remote.amount() != payment.getAmountInSubunits()
                || !payment.getCurrency().equals(remote.currency())) {
            log.warn("Payment {} does not match order {} (order, amount or currency)", remote.id(),
                    payment.getOrderId());
            throw ApiException.badRequest(VERIFICATION_FAILED);
        }
    }

    /** Idempotent replay of a verified order; a different payment id for it is refused. */
    private VerifyResponse alreadyPaid(Payment payment, VerifyRequest request) {
        boolean samePayment = payment.getProvider() == PaymentProvider.MOCK
                ? request.isMock()
                : payment.getPaymentId().equals(request.paymentId() == null ? null : request.paymentId().trim());
        if (!samePayment) {
            throw ApiException.conflict("This order has already been paid");
        }
        DuesResponse current = dues.findByStudentId(payment.getStudentId()).map(DuesResponse::from).orElse(null);
        return new VerifyResponse("Payment already verified", current, PaymentView.of(payment));
    }

    // --- helpers ------------------------------------------------------------------------

    private static void requireStudent(AuthenticatedUser caller) {
        if (caller.role() != Role.STUDENT) {
            throw ApiException.forbidden("Only students can pay dues");
        }
    }

    private static <T> T callRazorpay(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (RazorpayException ex) {
            log.error("{}", ex.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Payment provider unavailable, please try again");
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(VERIFICATION_FAILED);
        }
    }

    private static String randomHex(int bytes) {
        byte[] value = new byte[bytes];
        RANDOM.nextBytes(value);
        return HexFormat.of().formatHex(value);
    }

    private record Snapshot(BigDecimal library, BigDecimal lab, BigDecimal fees, BigDecimal total,
                            Payment openOrder) {
    }
}
