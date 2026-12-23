package com.ticketing.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email") @Size(max = 255, message = "Email must have at most 255 characters") String email,
        @NotBlank(message = "Password is required") @Size(min = 8, max = 72, message = "Password must have 8 to 72 characters") String password) {
}
