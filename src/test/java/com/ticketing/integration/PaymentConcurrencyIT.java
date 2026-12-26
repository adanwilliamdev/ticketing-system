package com.ticketing.integration;

import com.ticketing.gateway.GatewayStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.ticketing.domain.Event;
import com.ticketing.domain.Payment;
import com.ticketing.domain.PaymentMethod;
import com.ticketing.domain.PaymentStatus;
import com.ticketing.dto.PaymentRequest;
import com.ticketing.exception.BusinessException;
import com.ticketing.exception.DuplicatePaymentException;
import com.ticketing.integration.Concurrent.Outcome;
import com.ticketing.service.PaymentService;
import com.ticketing.service.ReservationService;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Garante que uma reserva é cobrada no máximo uma vez, mesmo sob requisições duplicadas ou concorrentes. */
class PaymentConcurrencyIT extends AbstractIntegrationTest {

    @Autowired
    ReservationService reservationService;
    @Autowired
    PaymentService paymentService;

    private String reserve(Event event, int seatNumber) {
        return reserveAs(reservationService, event, seat(seatNumber), "buyer@test.com")
                .reservationToken();
    }

    private static PaymentRequest pay(String token, String idempotencyKey) {
        return new PaymentRequest(token, PaymentMethod.PIX, idempotencyKey);
    }

    @Test
    void sameIdempotencyKeyInParallelChargesOnlyOnce() throws Exception {
        Event event = createEvent(5);
        String token = reserve(event, 1);
        String key = UUID.randomUUID().toString();

        List<Outcome<Payment>> results = Concurrent.run(10, i -> () -> paymentService.processPayment(pay(token, key)));

        // Todas recebem o resultado do único pagamento.
        assertThat(results).allMatch(Outcome::succeeded);

        assertThat(gateway.attempts()).as("cobranças no gateway").isEqualTo(1);
        assertThat(count("payments")).isEqualTo(1);
        assertThat(countWhere("payments", "COMPLETED")).isEqualTo(1);
        assertThat(ticketStatus(event, seat(1))).isEqualTo("SOLD");
        assertThat(reservationStatus(token)).isEqualTo("COMPLETED");
    }

    @Test
    void differentKeysForTheSameReservationChargeOnlyOnce() throws Exception {
        Event event = createEvent(5);
        String token = reserve(event, 1);

        // Cliente que gera uma chave nova a cada clique: a idempotência não protege, o lock da reserva sim.
        List<Outcome<Payment>> results = Concurrent.run(10,
                i -> () -> paymentService.processPayment(pay(token, UUID.randomUUID().toString())));

        assertThat(results).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(results).filteredOn(o -> !o.succeeded())
                .hasSize(9)
                .allSatisfy(o -> assertThat(o.error()).isInstanceOf(BusinessException.class));

        assertThat(gateway.attempts()).as("cobranças no gateway").isEqualTo(1);
        assertThat(count("payments")).isEqualTo(1);
        assertThat(ticketStatus(event, seat(1))).isEqualTo("SOLD");
    }

    @Test
    void repeatingASettledPaymentReturnsTheOriginalWithoutChargingAgain() {
        Event event = createEvent(5);
        String token = reserve(event, 1);
        String key = UUID.randomUUID().toString();

        Payment first = paymentService.processPayment(pay(token, key));
        assertThat(first.getStatus()).isEqualTo(PaymentStatus.COMPLETED);

        assertThat(paymentService.processPayment(pay(token, key)).getPaymentId()).isEqualTo(first.getPaymentId());
        assertThatThrownBy(() -> paymentService.processPayment(new PaymentRequest(token, PaymentMethod.CREDIT_CARD, key)))
                .isInstanceOf(DuplicatePaymentException.class);

        assertThat(gateway.attempts()).isEqualTo(1);
        assertThat(count("payments")).isEqualTo(1);
    }

    @Test
    void expiredReservationCannotBePaid() {
        Event event = createEvent(5);
        String token = reserve(event, 1);
        expire(token);

        assertThatThrownBy(() -> paymentService.processPayment(pay(token, UUID.randomUUID().toString())))
                .isInstanceOf(BusinessException.class);

        assertThat(gateway.attempts()).as("gateway nem chegou a ser chamado").isZero();
        assertThat(count("payments")).isZero();
    }

    @Test
    void declinedChargeKeepsTheReservationAndAllowsRetry() {
        Event event = createEvent(5);
        String token = reserve(event, 1);
        gateway.failNext(1);

        assertThatThrownBy(() -> paymentService.processPayment(pay(token, UUID.randomUUID().toString())))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Payment processing failed");

        assertThat(reservationStatus(token)).isEqualTo("ACTIVE");
        assertThat(ticketStatus(event, seat(1))).isEqualTo("RESERVED");

        Payment retry = paymentService.processPayment(pay(token, UUID.randomUUID().toString()));

        assertThat(retry.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(countWhere("payments", "FAILED")).isEqualTo(1);
        assertThat(countWhere("payments", "COMPLETED")).isEqualTo(1);
        assertThat(ticketStatus(event, seat(1))).isEqualTo("SOLD");
    }

    @Test
    void pendingPaymentProtectsTheSeatUntilReconciled() {
        Event event = createEvent(5);
        String token = reserve(event, 1);
        gateway.setDelayMs(9_000); // acima do timeout padrão de 8 s

        Payment payment = paymentService.processPayment(pay(token, UUID.randomUUID().toString()));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);

        expire(token);
        assertThat(reservationService.expireReservations()).isZero();
        assertThat(reservationService.releaseReservation(token))
                .isEqualTo(ReservationService.ReleaseResult.NOT_CANCELLED);

        await().atMost(Duration.ofSeconds(5))
                .until(() -> gateway.findStatus(payment.getPaymentId()) == GatewayStatus.APPROVED);
        jdbc.update("update payments set created_at = created_at - interval '10 minutes'");
        assertThat(paymentService.reconcilePendingPayments()).isEqualTo(1);

        assertThat(countWhere("payments", "COMPLETED")).isEqualTo(1);
        assertThat(ticketStatus(event, seat(1))).isEqualTo("SOLD");
    }

    @Test
    void paymentStillProcessingAtTheGatewayStaysPending() {
        Event event = createEvent(5);
        String token = reserve(event, 1);
        gateway.setDelayMs(9_000); // acima do timeout padrão de 8 s

        Payment payment = paymentService.processPayment(pay(token, UUID.randomUUID().toString()));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);

        gateway.forceStatus(GatewayStatus.PENDING);
        jdbc.update("update payments set created_at = created_at - interval '10 minutes'");

        assertThat(paymentService.reconcilePendingPayments()).isZero();
        assertThat(countWhere("payments", "PENDING")).isEqualTo(1);
        assertThat(ticketStatus(event, seat(1))).isEqualTo("RESERVED");
    }

    @Test
    void cancelWhileTheChargeIsInFlightCannotTakeBackAPaidSeat() throws Exception {
        Event event = createEvent(5);
        String token = reserve(event, 1);
        gateway.setDelayMs(600);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Payment> payment = executor.submit(
                    () -> paymentService.processPayment(pay(token, UUID.randomUUID().toString())));
            await().atMost(Duration.ofSeconds(5)).until(() -> gateway.attempts() >= 1);

            // O pagamento está no gateway segurando o lock da reserva; o cancelamento espera e depois
            // encontra a reserva já COMPLETED, então não pode devolver o assento.
            reservationService.releaseReservation(token);

            assertThat(payment.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        } finally {
            executor.shutdownNow();
        }

        assertThat(reservationStatus(token)).isEqualTo("COMPLETED");
        assertThat(ticketStatus(event, seat(1))).isEqualTo("SOLD");
        assertThat(availableTickets(event)).isEqualTo(4);
        assertThat(gateway.attempts()).isEqualTo(1);
    }
}
