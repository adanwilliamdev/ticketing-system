package com.ticketing.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.ticketing.exception.ErrorCode;
import org.junit.jupiter.api.Test;

class ErrorMessagesTest {

    @Test
    void translatesByCode() {
        assertEquals("Este assento não está mais disponível.", ErrorMessages.translate(ErrorCode.SEAT_UNAVAILABLE));
    }

    @Test
    void everyCodeHasAMessage() {
        for (ErrorCode code : ErrorCode.values()) {
            assertFalse(ErrorMessages.translate(code).isBlank());
        }
    }
}
