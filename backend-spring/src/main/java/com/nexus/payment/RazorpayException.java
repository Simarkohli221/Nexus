package com.nexus.payment;

/** Razorpay could not be reached or answered with an error. The message is safe to log. */
public class RazorpayException extends RuntimeException {

    public RazorpayException(String message) {
        super(message);
    }

    public RazorpayException(String message, Throwable cause) {
        super(message, cause);
    }
}
