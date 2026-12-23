package com.ticketing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateReservationRequest(
        @NotNull(message = "Event ID is required") @Positive(message = "Event ID must be positive") Long eventId,
        @NotBlank(message = "Seat number is required") @Size(max = 50, message = "Seat number must have at most 50 characters") String seatNumber) {
}
