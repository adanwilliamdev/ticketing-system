package com.ticketing.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ticketing.domain.PaymentMethod;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

class RequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void createReservationRequiresEventIdAndSeat() {
        var violations = validator.validate(new CreateReservationRequest(0L, ""));

        assertFalse(violations.isEmpty());
        assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("eventId")));
        assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("seatNumber")));
    }

    @Test
    void createReservationRejectsBlankSeat() {
        assertFalse(validator.validate(new CreateReservationRequest(1L, "   ")).isEmpty());
    }

    @Test
    void createReservationAcceptsMinimalPayload() {
        assertTrue(validator.validate(new CreateReservationRequest(1L, "A001")).isEmpty());
    }

    @Test
    void paymentRequestRequiresAllFields() {
        assertEquals(3, validator.validate(new PaymentRequest("", null, " ")).size());
    }

    @Test
    void paymentRequestAcceptsValidPayload() {
        assertTrue(validator.validate(new PaymentRequest("tok", PaymentMethod.PIX, "key")).isEmpty());
    }
}
