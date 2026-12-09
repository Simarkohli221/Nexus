package com.nexus.payment;

import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import com.nexus.payment.PaymentDtos.CreateOrderResponse;
import com.nexus.payment.PaymentDtos.VerifyRequest;
import com.nexus.payment.PaymentDtos.VerifyResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/payment}. {@code create-order} is the Node route and {@code createOrder} the one
 * the React client calls; both behave the same.
 */
@Tag(name = "Payments")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@RestController
@RequestMapping("/payment")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService service;

    /**
     * The body is never read: the amount comes from the caller's dues and the student is the
     * caller. Not binding it also means any (or no) Content-Type is accepted, so a body-less
     * POST is never refused with 415 before the authorization checks run.
     */
    @Operation(summary = "Create a payment order for the caller's outstanding dues (students). The amount is "
            + "computed on the server; any request body (such as the old client's amount) is ignored")
    @PostMapping({"/create-order", "/createOrder"})
    public CreateOrderResponse createOrder(@CurrentUser AuthenticatedUser user) {
        return service.createOrder(user);
    }

    @Operation(summary = "Verify a checkout result (signature, then the payment itself at Razorpay) and "
            + "reduce the dues. Repeating a verified request is harmless")
    @PostMapping("/verify")
    public VerifyResponse verify(@CurrentUser AuthenticatedUser user,
                                 @RequestBody(required = false) VerifyRequest request) {
        return service.verify(user, request);
    }
}
