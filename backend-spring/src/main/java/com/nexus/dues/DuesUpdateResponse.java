package com.nexus.dues;

/** {@code {"message": "Dues updated", "dues": {...}}}, as in the Node backend. */
public record DuesUpdateResponse(String message, DuesResponse dues) {
}
