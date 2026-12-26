package com.ticketing.exception;

/** Regra de negócio violada (HTTP 400). */
public class BusinessException extends TicketingException {

    public BusinessException(ErrorCode code) {
        super(code, code.message());
    }

    public BusinessException(ErrorCode code, String detail) {
        super(code, detail);
    }
}
