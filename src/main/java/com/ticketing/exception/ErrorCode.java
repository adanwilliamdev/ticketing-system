package com.ticketing.exception;

/** Identificador estável de cada erro de domínio. A mensagem (em inglês) pode mudar; o código não. */
public enum ErrorCode {
    EVENT_NOT_FOUND("Event not found"),
    SEAT_NOT_FOUND("Seat not found"),
    RESERVATION_NOT_FOUND("Reservation not found"),
    PAYMENT_NOT_FOUND("Payment not found"),
    SOLD_OUT("No tickets available for this event"),
    SEAT_UNAVAILABLE("Seat is not available"),
    SEAT_ALREADY_RESERVED("Seat already has an active reservation"),
    SEAT_LOCK_BUSY("Could not acquire lock for seat reservation"),
    RESERVATION_NOT_ACTIVE("Reservation is not active"),
    RESERVATION_EXPIRED("Reservation has expired"),
    RESERVATION_INVALID("Invalid or expired reservation"),
    RESERVATION_LOCK_BUSY("Could not acquire lock for reservation"),
    PAYMENT_LOCK_BUSY("Could not acquire lock for payment processing"),
    RESERVATION_LIMIT_REACHED("Active reservation limit reached"),
    TOO_MANY_RESERVATION_ATTEMPTS("Too many reservation attempts"),
    TOO_MANY_REGISTRATIONS("Too many registrations"),
    EMAIL_ALREADY_REGISTERED("Email already registered"),
    PASSWORD_TOO_LONG("Password is too long"),
    SALES_CLOSED("Event is not open for sales"),
    PAYMENT_IN_PROGRESS("Payment already in progress"),
    CANCEL_REFUSED("Reservation could not be cancelled"),
    DUPLICATE_PAYMENT("Payment already processed"),
    PAYMENT_DECLINED("Payment processing failed");

    private final String message;

    ErrorCode(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
