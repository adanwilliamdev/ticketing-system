package com.ticketing.job;

import com.ticketing.service.CancellationService;
import com.ticketing.service.PaymentService;
import com.ticketing.service.ReservationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expira reservas vencidas. Roda de imediato e agenda a próxima execução {@code interval-ms} DEPOIS que a
 * anterior terminar (sem sobreposição). Desligue com {@code EXPIRATION_JOB_ENABLED=false} em deploy sem
 * processo permanente e chame {@code POST /internal/expire-reservations} por um cron externo.
 */
@Component
@ConditionalOnProperty(prefix = "ticketing.expiration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ReservationExpirationJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpirationJob.class);

    private final ReservationService reservations;
    private final PaymentService payments;
    private final CancellationService cancellations;

    public ReservationExpirationJob(ReservationService reservations, PaymentService payments,
                                    CancellationService cancellations) {
        this.reservations = reservations;
        this.payments = payments;
        this.cancellations = cancellations;
    }

    @Scheduled(fixedDelayString = "${ticketing.expiration.interval-ms:60000}", initialDelay = 0)
    public void expire() {
        safely("expiration", reservations::expireReservations);
    }

    /** Separado da expiração: um gateway lento não impede a liberação de assentos. */
    @Scheduled(fixedDelayString = "${ticketing.expiration.interval-ms:60000}", initialDelay = 0)
    public void reconcile() {
        safely("reconciliation", () -> {
            payments.reconcilePendingPayments();
            cancellations.processCancelledEvents();
        });
    }

    private static void safely(String name, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException error) {
            log.error("Job {} failed: {}", name, error.getMessage());
        }
    }
}
