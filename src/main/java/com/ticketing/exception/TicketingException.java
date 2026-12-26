package com.ticketing.exception;

/** Base das exceções de domínio. */
public abstract class TicketingException extends RuntimeException {

    private final ErrorCode code;

    protected TicketingException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
