package com.ticketing.service;

import org.springframework.data.domain.PageRequest;
import com.ticketing.exception.ErrorCode;
import com.ticketing.config.LimitProperties;
import com.ticketing.exception.TooManyRequestsException;
import com.ticketing.security.RateLimiter;
import com.ticketing.domain.EventStatus;
import com.ticketing.domain.PaymentStatus;
import com.ticketing.repository.PaymentRepository;
import com.ticketing.config.TicketingProperties;
import com.ticketing.domain.Event;
import com.ticketing.domain.Reservation;
import com.ticketing.domain.ReservationStatus;
import com.ticketing.domain.Ticket;
import com.ticketing.domain.TicketStatus;
import com.ticketing.dto.CreateReservationRequest;
import com.ticketing.dto.ReservationResponse;
import com.ticketing.exception.BusinessException;
import com.ticketing.exception.ResourceNotFoundException;
import com.ticketing.lock.LockOptions;
import com.ticketing.lock.LockResult;
import com.ticketing.lock.RedisLockManager;
import com.ticketing.mapper.Mappers;
import com.ticketing.repository.EventRepository;
import com.ticketing.repository.ReservationRepository;
import com.ticketing.repository.ReservationView;
import com.ticketing.repository.TicketRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Regras de reserva. Ordem das operações em escritas: lock distribuído -> transação -> COMMIT -> libera o lock.
 * Ordem fixa de locks de linha (assento -> reserva -> evento) em todos os fluxos, para que transações
 * concorrentes nunca se travem em ciclo.
 */
@Service
public class ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);

    static final LockOptions CREATE_LOCK = new LockOptions(5_000, 10_000);
    static final LockOptions RELEASE_LOCK = new LockOptions(5_000, 5_000);
    public static final int CONFIRM_EXTENSION_MINUTES = 5;
    private static final int BATCH_SIZE = 100;
    private static final int MAX_BATCHES_PER_RUN = 50;

    private final EventRepository events;
    private final TicketRepository tickets;
    private final ReservationRepository reservations;
    private final RedisLockManager locks;
    private final RateLimiter limiter;
    private final LimitProperties limits;
    private final PaymentRepository payments;
    private final ReservationTokenGenerator tokens;
    private final TransactionTemplate tx;
    private final int timeoutMinutes;

    public ReservationService(EventRepository events, TicketRepository tickets, ReservationRepository reservations,
                              RedisLockManager locks, ReservationTokenGenerator tokens, PaymentRepository payments,
                              RateLimiter limiter, LimitProperties limits,
                              PlatformTransactionManager transactionManager, TicketingProperties properties) {
        this.events = events;
        this.tickets = tickets;
        this.reservations = reservations;
        this.locks = locks;
        this.limiter = limiter;
        this.limits = limits;
        this.payments = payments;
        this.tokens = tokens;
        this.tx = new TransactionTemplate(transactionManager);
        this.timeoutMinutes = properties.reservationTimeoutMinutes();
    }

    /** "Agora" em UTC sem fuso, para casar com as colunas TIMESTAMP do banco. */
    static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    public ReservationView getReservationByToken(String token) {
        return reservations.findViewByToken(token)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.RESERVATION_NOT_FOUND));
    }

    /** As 100 reservas mais recentes do usuário. */
    public List<ReservationResponse> listForUser(String userId) {
        LocalDateTime now = now();
        return reservations.findViewsByUser(userId, PageRequest.of(0, 100)).stream()
                .map(view -> Mappers.toReservationResponse(view, now))
                .toList();
    }

    public ReservationResponse createReservation(CreateReservationRequest request, String userId, String email,
                                                 String clientIp) {
        if (!limiter.tryAcquire("reserve:" + clientIp, limits.reservationAttemptsPerMinute(), 60)) {
            throw new TooManyRequestsException(ErrorCode.TOO_MANY_RESERVATION_ATTEMPTS);
        }
        String lockKey = "event:" + request.eventId() + ":ticket:" + request.seatNumber();
        LockResult<ReservationResponse> result =
                locks.tryWithLock(lockKey, CREATE_LOCK, () -> tx.execute(status -> doCreate(request, userId, email, clientIp)));
        if (!result.acquired()) {
            throw new BusinessException(ErrorCode.SEAT_LOCK_BUSY);
        }
        return result.value();
    }

    private ReservationResponse doCreate(CreateReservationRequest request, String userId, String email,
                                         String clientIp) {
        // Sempre usuário e depois IP, antes dos locks de linha: não há ciclo possível.
        reservations.lockForLimit("limit:user:" + userId);
        reservations.lockForLimit("limit:ip:" + clientIp);
        if (reservations.countByUserIdAndStatusAndExpiresAtAfter(userId, ReservationStatus.ACTIVE, now())
                >= limits.activePerUser()
                || reservations.countByClientIpAndStatusAndExpiresAtAfter(clientIp, ReservationStatus.ACTIVE, now())
                >= limits.activePerIp()) {
            throw new BusinessException(ErrorCode.RESERVATION_LIMIT_REACHED);
        }

        Event event = events.findById(request.eventId())
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.EVENT_NOT_FOUND));
        if (event.getStatus() != EventStatus.PUBLISHED || !event.getStartDateTime().isAfter(now())) {
            throw new BusinessException(ErrorCode.SALES_CLOSED);
        }
        if (event.getAvailableTickets() <= 0) {
            throw new BusinessException(ErrorCode.SOLD_OUT);
        }

        Ticket ticket = tickets.findByEventAndSeatForUpdate(request.eventId(), request.seatNumber())
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.SEAT_NOT_FOUND));
        if (ticket.getStatus() != TicketStatus.AVAILABLE) {
            throw new BusinessException(ErrorCode.SEAT_UNAVAILABLE);
        }
        if (reservations.existsByTicketIdAndStatus(ticket.getId(), ReservationStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.SEAT_ALREADY_RESERVED);
        }

        LocalDateTime now = now();
        ticket.changeStatus(TicketStatus.RESERVED);

        Reservation reservation = reservations.saveAndFlush(new Reservation(
                tokens.generate(),
                event.getId(),
                ticket.getId(),
                userId,
                email,
                clientIp,
                now.plusMinutes(timeoutMinutes)));

        // Por último, para a linha do evento (disputada por todos os assentos) ficar travada o mínimo possível.
        if (events.takeSeat(event.getId(), now) == 0) {
            throw new BusinessException(ErrorCode.SOLD_OUT);
        }

        log.info("Reservation created successfully: {}", reservation.getReservationToken());
        return Mappers.toReservationResponse(new ReservationView(
                reservation.getId(),
                reservation.getReservationToken(),
                reservation.getEventId(),
                reservation.getTicketId(),
                reservation.getUserId(),
                reservation.getUserEmail(),
                reservation.getExpiresAt(),
                reservation.getStatus(),
                event.getName(),
                event.getPrice(),
                ticket.getSeatNumber()), now);
    }

    /** Resultado de um pedido de liberação. */
    public enum ReleaseResult {
        RELEASED, ALREADY_CANCELLED, NOT_CANCELLED
    }

    /**
     * Devolve o assento e a vaga do evento e cancela a reserva, se ela ainda estiver ACTIVE e não houver
     * pagamento em aberto. <b>Deve rodar dentro de uma transação.</b> Tudo é relido já com lock.
     */
    private ReleaseResult release(ReservationView reservation, boolean onlyIfExpired) {
        Ticket ticket = tickets.findByIdForUpdate(reservation.ticketId()).orElse(null);
        Reservation current = reservations.findByIdForUpdate(reservation.id()).orElse(null);
        if (current == null) {
            return ReleaseResult.NOT_CANCELLED;
        }
        if (current.getStatus() == ReservationStatus.CANCELLED) {
            return ReleaseResult.ALREADY_CANCELLED;
        }
        if (current.getStatus() != ReservationStatus.ACTIVE
                || (onlyIfExpired && !now().isAfter(current.getExpiresAt()))
                || payments.existsByReservationIdAndStatus(current.getId(), PaymentStatus.PENDING)) {
            return ReleaseResult.NOT_CANCELLED;
        }

        if (ticket != null) {
            ticket.changeStatus(TicketStatus.AVAILABLE);
        }
        current.setStatus(ReservationStatus.CANCELLED);
        events.returnSeat(reservation.eventId());
        return ReleaseResult.RELEASED;
    }

    public ReleaseResult releaseReservation(String token) {
        return releaseWithLock(getReservationByToken(token), false);
    }

    private ReleaseResult releaseWithLock(ReservationView reservation, boolean onlyIfExpired) {
        String token = reservation.reservationToken();
        LockResult<ReleaseResult> result = locks.tryWithLock("reservation:" + token, RELEASE_LOCK,
                () -> tx.execute(status -> release(reservation, onlyIfExpired)));

        if (!result.acquired()) {
            log.warn("Reservation {} not released: lock busy", token);
            return ReleaseResult.NOT_CANCELLED;
        }
        if (result.value() == ReleaseResult.RELEASED) {
            log.info("Reservation released: {}", token);
        }
        return result.value();
    }

    public int expireReservations() {
        LocalDateTime cutoff = now();
        int released = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            List<ReservationView> expired = reservations.findExpiredActive(cutoff, PageRequest.of(0, BATCH_SIZE));
            int releasedInBatch = 0;
            for (ReservationView reservation : expired) {
                try {
                    if (releaseWithLock(reservation, true) == ReleaseResult.RELEASED) {
                        releasedInBatch++;
                    }
                } catch (RuntimeException error) {
                    log.error("Error processing expired reservation: {} ({})", reservation.reservationToken(),
                            error.getMessage());
                }
            }
            released += releasedInBatch;
            // Sem progresso (locks ocupados), deixa para a próxima execução em vez de girar em falso.
            if (expired.size() < BATCH_SIZE || releasedInBatch == 0) {
                break;
            }
        }
        if (released > 0) {
            log.info("Released {} expired reservations", released);
        }
        return released;
    }

    /** Reserva de outro usuário responde como inexistente, para não revelar que existe. */
    public ReservationView requireOwner(String token, String userId) {
        ReservationView reservation = getReservationByToken(token);
        if (!userId.equals(reservation.userId())) {
            throw new ResourceNotFoundException(ErrorCode.RESERVATION_NOT_FOUND);
        }
        return reservation;
    }

    public ReservationResponse confirmReservation(String token) {
        ReservationView reservation = getReservationByToken(token);
        LocalDateTime now = now();

        if (reservation.status() != ReservationStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.RESERVATION_NOT_ACTIVE);
        }
        if (reservation.isExpired(now)) {
            throw new BusinessException(ErrorCode.RESERVATION_EXPIRED);
        }

        LocalDateTime proposed = now.plusMinutes(CONFIRM_EXTENSION_MINUTES);
        LocalDateTime expiresAt = tx.execute(status -> reservations.findByIdForUpdate(reservation.id())
                .filter(current -> current.getStatus() == ReservationStatus.ACTIVE
                        && !now().isAfter(current.getExpiresAt()))
                .map(current -> {
                    current.extendDeadline(proposed);
                    return current.getExpiresAt();
                })
                .orElse(null));
        if (expiresAt == null) {
            throw new BusinessException(ErrorCode.RESERVATION_NOT_ACTIVE);
        }

        return Mappers.toReservationResponse(reservation.withExpiresAt(expiresAt), now);
    }

    /** O prazo só pode ser estendido uma vez. */
    public boolean isDeadlineExtended(long reservationId) {
        return reservations.findById(reservationId).map(Reservation::isDeadlineExtended).orElse(false);
    }

    public ReservationResponse getReservationResponseByToken(String token) {
        return Mappers.toReservationResponse(getReservationByToken(token), now());
    }

    public boolean isReservationValid(String token) {
        return reservations.findViewByToken(token)
                .map(r -> r.status() == ReservationStatus.ACTIVE && !r.isExpired(now()))
                .orElse(false);
    }
}
