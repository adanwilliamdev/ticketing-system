package com.ticketing.exception;

/** Limite de uso excedido (HTTP 429). */
public class TooManyRequestsException extends TicketingException {

    public TooManyRequestsException(String message) {
        super(message);
    }
}
