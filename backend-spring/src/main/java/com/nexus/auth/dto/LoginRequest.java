package com.nexus.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(max = 1024) String password) {

    /** Trims the email before validation runs. The password is used exactly as typed. */
    public LoginRequest {
        email = email == null ? null : email.trim();
    }
}
