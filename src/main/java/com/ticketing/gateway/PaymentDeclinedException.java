package com.ticketing.gateway;

/** Recusa definitiva: o gateway garante que nada foi cobrado. */
public class PaymentDeclinedException extends RuntimeException {

    public PaymentDeclinedException(String message) {
        super(message);
    }
}
