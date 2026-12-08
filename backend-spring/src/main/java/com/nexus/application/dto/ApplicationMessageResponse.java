package com.nexus.application.dto;

/**
 * {@code {message, application}}, as returned by create, approve and reject.
 */
public record ApplicationMessageResponse(String message, ApplicationResponse application) {
}
