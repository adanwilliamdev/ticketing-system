package com.ticketing.api;

import com.ticketing.security.AccountPrincipal;
import com.ticketing.service.ReservationService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.ticketing.domain.Payment;
import com.ticketing.domain.PaymentStatus;
import org.springframework.http.ResponseEntity;
import com.ticketing.dto.PaymentRequest;
import com.ticketing.dto.PaymentResponse;
import com.ticketing.mapper.Mappers;
import com.ticketing.service.PaymentService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

    private final PaymentService payments;
    private final ReservationService reservations;

    public PaymentController(PaymentService payments, ReservationService reservations) {
        this.payments = payments;
        this.reservations = reservations;
    }

    @PostMapping
    public ResponseEntity<PaymentResponse> process(@Valid @RequestBody PaymentRequest body,
            @AuthenticationPrincipal AccountPrincipal me) {
        reservations.requireOwner(body.reservationToken(), me.userId());
        log.info("Processing payment with idempotency key: {}", body.idempotencyKey());
        Payment payment = payments.processPayment(body);
        // 202: cobrança enviada, resultado ainda não confirmado.
        HttpStatus status = payment.getStatus() == PaymentStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(Mappers.toPaymentResponse(payment));
    }

    @GetMapping("/idempotency/{key}")
    public PaymentResponse getByIdempotencyKey(@PathVariable("key") String key,
            @AuthenticationPrincipal AccountPrincipal me) {
        Payment payment = payments.getPaymentByIdempotencyKey(key);
        payments.requireOwner(payment, me.userId());
        return Mappers.toPaymentResponse(payment);
    }

    @GetMapping("/reservation/{token}")
    public PaymentResponse getByReservation(@PathVariable("token") String token,
            @AuthenticationPrincipal AccountPrincipal me) {
        reservations.requireOwner(token, me.userId());
        return Mappers.toPaymentResponse(payments.getPaymentByReservationToken(token));
    }
}
