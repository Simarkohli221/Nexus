package com.nexus.payment;

import com.nexus.common.exception.ApiException;
import com.nexus.common.web.PublicEndpoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/payment/webhook}, called by Razorpay. No user token is used or accepted as
 * authority here: the request is trusted only if its {@code X-Razorpay-Signature} verifies
 * against the raw body with the webhook secret.
 */
@Tag(name = "Payments")
@RestController
public class RazorpayWebhookController {

    /** Razorpay events are a few kilobytes; anything far larger is not one. */
    static final int MAX_BODY_BYTES = 256 * 1024;

    private final RazorpayWebhookService service;

    public RazorpayWebhookController(RazorpayWebhookService service) {
        this.service = service;
    }

    @Operation(summary = "Razorpay webhook (signature-verified; not for clients)")
    @PublicEndpoint
    @PostMapping("/payment/webhook")
    public RazorpayWebhookService.Result webhook(
            HttpServletRequest request,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature,
            @RequestHeader(value = "X-Razorpay-Event-Id", required = false) String eventId) throws IOException {
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(MAX_BODY_BYTES + 1);
        }
        if (body.length > MAX_BODY_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Webhook body too large");
        }
        return service.handle(body, signature, eventId);
    }
}
