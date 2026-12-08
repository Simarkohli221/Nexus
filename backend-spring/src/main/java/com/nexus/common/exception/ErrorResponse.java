package com.nexus.common.exception;

/**
 * Error body used by every endpoint: {@code {"message": "..."}}, the same shape the
 * Node backend returned and the React frontend reads ({@code err.response.data.message}).
 */
public record ErrorResponse(String message) {
}
