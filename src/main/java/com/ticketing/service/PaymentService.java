package com.ticketing.service;

import com.ticketing.repository.EventRepository;
import com.ticketing.domain.Event;
import com.ticketing.domain.EventStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import java.util.List;
import com.ticketing.exception.ErrorCode;
import com.ticketing.config.TicketingProperties;
import com.ticketing.gateway.GatewayStatus;
import com.ticketing.gateway.PaymentDeclinedException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import com.ticketing.domain.Payment;
import com.ticketing.domain.PaymentMethod;
import com.ticketing.domain.PaymentStatus;
import com.ticketing.domain.Reservation;
import com.ticketing.domain.ReservationStatus;
import com.ticketing.domain.Ticket;
import com.ticketing.domain.TicketStatus;
import com.ticketing.dto.PaymentRequest;
import com.ticketing.exception.BusinessException;
import com.ticketing.exception.DuplicatePaymentException;
import com.ticketing.exception.ResourceNotFoundException;
import com.ticketing.gateway.GatewayCharge;
import com.ticketing.gateway.PaymentGateway;
import com.ticketing.lock.LockOptions;
import com.ticketing.lock.LockResult;
import com.ticketing.lock.RedisLockManager;
import com.ticketing.repository.PaymentRepository;
import com.ticketing.repository.ReservationRepository;
import com.ticketing.repository.ReservationView;
import com.ticketing.repository.TicketRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Processamento de pagamentos com idempotência, exclusão mútua e cobrança fora de transação. */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    static final LockOptions PAYMENT_LOCK = new LockOptions(10_000, 30_000);
    static final LockOptions RESERVATION_LOCK = new LockOptions(5_000, 20_000);
    static final String CURRENCY = "BRL";
    private static final int RECONCILIATION_BATCH = 100;

    private final ReservationService reservationService;
    private final ReservationRepository reservations;
    private final TicketRepository tickets;
    private final PaymentRepository payments;
    private final RedisLockManager locks;
    private final PaymentGateway gateway;
    private final TransactionTemplate tx;
    private final long gatewayTimeoutMs;
    private final long reconciliationAfterMs;
    private final long reviewAfterMs;
    private final EventRepository events;
    private final ExecutorService gatewayCalls = Executors.newVirtualThreadPerTaskExecutor();

    public PaymentService(ReservationService reservationService, ReservationRepository reservations,
                          TicketRepository tickets, PaymentRepository payments, RedisLockManager locks,
                          PaymentGateway gateway, PlatformTransactionManager transactionManager,
                          TicketingProperties properties, EventRepository events,
                          @Value("${ticketing.payment-review-after-ms:1800000}") long reviewAfterMs) {
        this.events = events;
        this.reviewAfterMs = reviewAfterMs;
        this.reservationService = reservationService;
        this.reservations = reservations;
        this.tickets = tickets;
        this.payments = payments;
        this.locks = locks;
        this.gateway = gateway;
        this.tx = new TransactionTemplate(transactionManager);
        this.gatewayTimeoutMs = properties.paymentGatewayTimeoutMs();
        this.reconciliationAfterMs = properties.reconciliationAfterMs();
    }

    public Payment processPayment(PaymentRequest request) {
        LockResult<Payment> result = locks.tryWithLock("payment:" + request.idempotencyKey(), PAYMENT_LOCK,
                () -> processLocked(request));
        if (!result.acquired()) {
            throw new BusinessException(ErrorCode.PAYMENT_LOCK_BUSY);
        }
        return result.value();
    }

    private Payment processLocked(PaymentRequest request) {
        // 1. Idempotência: a mesma requisição repetida recebe o resultado original.
        Payment previous = payments.findByIdempotencyKey(request.idempotencyKey()).orElse(null);
        if (previous != null) {
            return replay(previous, request);
        }

        // 2. A reserva existe, está ativa e não expirou?
        if (!reservationService.isReservationValid(request.reservationToken())) {
            throw new BusinessException(ErrorCode.RESERVATION_INVALID);
        }
        ReservationView reservation = reservationService.getReservationByToken(request.reservationToken());

        // 3. Exclusão mútua sobre a reserva (job de expiração, cancelamento e outros pagamentos).
        LockResult<Payment> inner = locks.tryWithLock("reservation:" + request.reservationToken(), RESERVATION_LOCK,
                () -> chargeAndSettle(reservation, request));
        if (!inner.acquired()) {
            throw new BusinessException(ErrorCode.RESERVATION_LOCK_BUSY);
        }
        return inner.value();
    }

    private Payment replay(Payment previous, PaymentRequest request) {
        boolean sameRequest = reservations.findViewById(previous.getReservationId())
                .map(r -> r.reservationToken().equals(request.reservationToken()))
                .orElse(false)
                && previous.getPaymentMethod() == request.paymentMethod();
        if (!sameRequest) {
            log.warn("Idempotency key reused with a different request: {}", request.idempotencyKey());
            throw new DuplicatePaymentException(ErrorCode.DUPLICATE_PAYMENT);
        }
        if (previous.getStatus() == PaymentStatus.FAILED) {
            throw new BusinessException(ErrorCode.PAYMENT_DECLINED,
                    "Payment processing failed: " + previous.getFailureReason());
        }
        return previous;
    }

    private Payment chargeAndSettle(ReservationView stale, PaymentRequest request) {
        // Releitura já com o lock da reserva: entre a validação e a aquisição do lock, outro pagamento pode ter
        // concluído (ou o job de expiração ter cancelado). Sem isso, cobraríamos duas vezes.
        ReservationView reservation = reservationService.getReservationByToken(stale.reservationToken());
        if (reservation.status() != ReservationStatus.ACTIVE || reservation.isExpired(ReservationService.now())) {
            throw new BusinessException(ErrorCode.RESERVATION_INVALID);
        }

        String paymentId = UUID.randomUUID().toString();
        BigDecimal amount = reservation.eventPrice();

        // 1) Registra a intenção ANTES de cobrar: nenhuma cobrança fica sem rastro e o assento fica protegido.
        Payment pending = tx.execute(status -> openPayment(paymentId, request, reservation, amount));

        // 2) A chamada ao gateway fica FORA de qualquer transação.
        GatewayCharge charge = new GatewayCharge(paymentId, amount, CURRENCY, request.paymentMethod().name(),
                reservation.reservationToken());
        Future<?> call = gatewayCalls.submit(() -> gateway.charge(charge));
        try {
            call.get(gatewayTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException error) {
            if (error.getCause() instanceof PaymentDeclinedException declined) {
                settle(paymentId, reservation, false, declined.getMessage());
                throw new BusinessException(ErrorCode.PAYMENT_DECLINED,
                        "Payment processing failed: " + declined.getMessage());
            }
            log.error("Unknown gateway result for payment {}", paymentId, error.getCause());
            return pending;
        } catch (TimeoutException error) {
            log.warn("Gateway timeout for payment {}; awaiting reconciliation", paymentId);
            return pending;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return pending;
        }

        // 3) Aprovado: efetiva a venda.
        return settle(paymentId, reservation, true, null);
    }

    private Payment openPayment(String paymentId, PaymentRequest request, ReservationView reservation,
                                BigDecimal amount) {
        // Ordem de locks: assento -> reserva (subsequência de evento -> assento -> reserva).
        tickets.findByIdForUpdate(reservation.ticketId())
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.SEAT_NOT_FOUND));
        Reservation current = reservations.findByIdForUpdate(reservation.id()).orElse(null);
        if (events.findById(reservation.eventId()).map(Event::getStatus).orElse(null) == EventStatus.CANCELLED) {
            throw new BusinessException(ErrorCode.SALES_CLOSED);
        }
        if (current == null || current.getStatus() != ReservationStatus.ACTIVE
                || ReservationService.now().isAfter(current.getExpiresAt())) {
            throw new BusinessException(ErrorCode.RESERVATION_INVALID);
        }
        if (payments.existsByReservationIdAndStatus(reservation.id(), PaymentStatus.PENDING)) {
            throw new BusinessException(ErrorCode.PAYMENT_IN_PROGRESS);
        }
        return insertPayment(paymentId, request, reservation, amount);
    }

    /** Conclui um pagamento PENDING. É idempotente: se já foi resolvido, devolve o estado atual. */
    private Payment settle(String paymentId, ReservationView reservation, boolean approved, String reason) {
        return tx.execute(status -> {
            Ticket ticket = tickets.findByIdForUpdate(reservation.ticketId())
                    .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.SEAT_NOT_FOUND));
            Reservation current = reservations.findByIdForUpdate(reservation.id())
                    .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.RESERVATION_NOT_FOUND));
            Payment payment = payments.findByPaymentIdForUpdate(paymentId)
                    .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.PAYMENT_NOT_FOUND));
            if (payment.getStatus() != PaymentStatus.PENDING) {
                return payment;
            }
            if (!approved) {
                // A reserva continua ativa: o cliente pode tentar de novo até o prazo acabar.
                payment.fail(reason);
                return payment;
            }
            payment.complete(ReservationService.now());
            ticket.changeStatus(TicketStatus.SOLD);
            current.setStatus(ReservationStatus.COMPLETED);
            log.info("Payment processed successfully: {}", payment.getId());
            return payment;
        });
    }

    /** Resolve pagamentos que ficaram PENDING (timeout, queda da aplicação ou falha ao efetivar). */
    public int reconcilePendingPayments() {
        LocalDateTime limit = ReservationService.now().minus(Duration.ofMillis(reconciliationAfterMs));
        int resolved = 0;
        long afterId = 0;
        List<Payment> batch;
        do {
            batch = payments.findByStatusAndCreatedAtBeforeAndIdGreaterThanOrderById(PaymentStatus.PENDING, limit,
                    afterId, PageRequest.of(0, RECONCILIATION_BATCH));
            for (Payment payment : batch) {
                afterId = payment.getId();
                try {
                    ReservationView reservation = reservations.findViewById(payment.getReservationId()).orElseThrow();
                    LockResult<Payment> result = locks.tryWithLock("reservation:" + reservation.reservationToken(),
                            RESERVATION_LOCK, () -> {
                                GatewayStatus outcome = queryStatus(payment.getPaymentId());
                                if (outcome == GatewayStatus.PENDING) {
                                    return payment;
                                }
                                return settle(payment.getPaymentId(), reservation, outcome == GatewayStatus.APPROVED,
                                        "Reconciliation: " + outcome);
                            });
                    if (result.acquired() && result.value().getStatus() != PaymentStatus.PENDING) {
                        resolved++;
                        continue;
                    }
                } catch (RuntimeException error) {
                    log.error("Could not reconcile payment {}", payment.getPaymentId(), error);
                }
                flagIfStuck(payment);
            }
        } while (batch.size() == RECONCILIATION_BATCH);
        return resolved;
    }

    private GatewayStatus queryStatus(String paymentId) {
        GatewayStatus status = await(gatewayCalls.submit(() -> gateway.findStatus(paymentId)));
        return status == null ? GatewayStatus.PENDING : status;
    }

    /** Espera a resposta do gateway por no máximo o timeout configurado. */
    private <T> T await(Future<T> call) {
        try {
            return call.get(gatewayTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException error) {
            call.cancel(true);
            throw new IllegalStateException("Gateway timeout", error);
        } catch (ExecutionException error) {
            throw new IllegalStateException("Gateway error", error.getCause());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling gateway", error);
        }
    }

    /**
     * Pendente há tempo demais: sinaliza para revisão humana. O assento NÃO é liberado sozinho, porque a
     * cobrança ainda pode ter sido feita. A reconciliação continua tentando.
     */
    private void flagIfStuck(Payment payment) {
        if (payment.isReviewRequired()
                || payment.getCreatedAt().isAfter(ReservationService.now().minus(Duration.ofMillis(reviewAfterMs)))) {
            return;
        }
        tx.executeWithoutResult(status -> payments.findByPaymentIdForUpdate(payment.getPaymentId())
                .filter(current -> current.getStatus() == PaymentStatus.PENDING)
                .ifPresent(current -> {
                    current.requireReview();
                    log.error("ALERT: payment {} still pending, manual review required", current.getPaymentId());
                }));
    }

    public List<Payment> paymentsUnderReview() {
        return payments.findByStatusAndReviewRequiredTrue(PaymentStatus.PENDING);
    }

    /** Decisão manual de um administrador, depois de conferir a cobrança no painel do provedor. */
    public void resolveManually(String paymentId, boolean approved) {
        Payment payment = payments.findByPaymentId(paymentId)
                .filter(Payment::isReviewRequired)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.PAYMENT_NOT_FOUND));
        ReservationView reservation = reservations.findViewById(payment.getReservationId()).orElseThrow();
        LockResult<Payment> result = locks.tryWithLock("reservation:" + reservation.reservationToken(),
                RESERVATION_LOCK, () -> settle(paymentId, reservation, approved, "Manual review"));
        if (!result.acquired()) {
            throw new BusinessException(ErrorCode.RESERVATION_LOCK_BUSY);
        }
    }

    /** Estorna a compra de um evento cancelado e encerra a reserva. Seguro para repetir. */
    public boolean refund(ReservationView reservation) {
        LockResult<Boolean> result = locks.tryWithLock("reservation:" + reservation.reservationToken(),
                RESERVATION_LOCK, () -> {
                    Payment payment = payments.findFirstByReservationIdOrderByIdDesc(reservation.id())
                            .filter(p -> p.getStatus() == PaymentStatus.COMPLETED)
                            .orElse(null);
                    if (payment == null) {
                        return false;
                    }
                    await(gatewayCalls.submit(() -> {
                        gateway.refund(payment.getPaymentId(), payment.getAmount());
                        return true;
                    }));
                    tx.executeWithoutResult(status -> {
                        Ticket ticket = tickets.findByIdForUpdate(reservation.ticketId()).orElseThrow();
                        Reservation current = reservations.findByIdForUpdate(reservation.id()).orElseThrow();
                        payments.findByPaymentIdForUpdate(payment.getPaymentId()).orElseThrow().refund();
                        ticket.changeStatus(TicketStatus.CANCELLED);
                        current.setStatus(ReservationStatus.CANCELLED);
                    });
                    log.info("Payment {} refunded", payment.getPaymentId());
                    return true;
                });
        return result.acquired() && result.value();
    }

    public boolean isPaymentPending(String token) {
        ReservationView reservation = reservationService.getReservationByToken(token);
        return payments.existsByReservationIdAndStatus(reservation.id(), PaymentStatus.PENDING);
    }

    /** A tentativa mais recente da reserva foi recusada? */
    public boolean lastPaymentFailed(String token) {
        ReservationView reservation = reservationService.getReservationByToken(token);
        return payments.findFirstByReservationIdOrderByIdDesc(reservation.id())
                .map(payment -> payment.getStatus() == PaymentStatus.FAILED)
                .orElse(false);
    }

    private Payment insertPayment(String paymentId, PaymentRequest request, ReservationView reservation,
                                  BigDecimal amount) {
        try {
            return payments.saveAndFlush(new Payment(paymentId, request.idempotencyKey(), reservation.id(),
                    reservation.ticketId(), amount, CURRENCY, PaymentStatus.PENDING, request.paymentMethod(),
                    null, null, null));
        } catch (DataIntegrityViolationException error) {
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(error);
            String detail = cause.getMessage() == null ? "" : cause.getMessage();
            if (detail.contains("idempotency_key")) {
                throw new DuplicatePaymentException(ErrorCode.DUPLICATE_PAYMENT);
            }
            if (detail.contains("uk_payments_open_reservation")) {
                throw new BusinessException(ErrorCode.PAYMENT_IN_PROGRESS);
            }
            throw error;
        }
    }

    public Payment getPaymentByIdempotencyKey(String idempotencyKey) {
        return payments.findByIdempotencyKey(idempotencyKey)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.PAYMENT_NOT_FOUND));
    }

    /** Garante que o pagamento pertence a uma reserva do usuário. */
    public void requireOwner(Payment payment, String userId) {
        boolean owner = reservations.findViewById(payment.getReservationId())
                .map(r -> userId.equals(r.userId()))
                .orElse(false);
        if (!owner) {
            throw new ResourceNotFoundException(ErrorCode.PAYMENT_NOT_FOUND);
        }
    }

    public Payment getPaymentByReservationToken(String token) {
        ReservationView reservation = reservationService.getReservationByToken(token);
        return payments.findFirstByReservationIdOrderByIdDesc(reservation.id())
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.PAYMENT_NOT_FOUND));
    }
}
