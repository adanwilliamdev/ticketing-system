package com.ticketing.service;

import com.ticketing.domain.Event;
import com.ticketing.domain.EventStatus;
import com.ticketing.domain.ReservationStatus;
import com.ticketing.repository.EventRepository;
import com.ticketing.repository.ReservationRepository;
import com.ticketing.repository.ReservationView;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Encerra reservas e estorna compras de eventos cancelados. Roda no job, uma reserva por vez: falhas ficam
 * para a próxima execução, e pagamentos ainda pendentes são tratados depois de reconciliados.
 */
@Service
public class CancellationService {

    private static final Logger log = LoggerFactory.getLogger(CancellationService.class);

    private static final int BATCH_SIZE = 100;

    private final EventRepository events;
    private final ReservationRepository reservations;
    private final ReservationService reservationService;
    private final PaymentService payments;

    public CancellationService(EventRepository events, ReservationRepository reservations,
                               ReservationService reservationService, PaymentService payments) {
        this.events = events;
        this.reservations = reservations;
        this.reservationService = reservationService;
        this.payments = payments;
    }

    public void processCancelledEvents() {
        for (Event event : events.findByStatus(EventStatus.CANCELLED)) {
            long afterId = 0;
            List<ReservationView> open;
            do {
                open = reservations.findViewsByEventAfter(event.getId(),
                        List.of(ReservationStatus.ACTIVE, ReservationStatus.COMPLETED), afterId,
                        PageRequest.of(0, BATCH_SIZE));
                for (ReservationView reservation : open) {
                    close(event, reservation);
                    afterId = reservation.id();
                }
            } while (open.size() == BATCH_SIZE);
        }
    }

    private void close(Event event, ReservationView reservation) {
        try {
            if (reservation.status() == ReservationStatus.ACTIVE) {
                reservationService.releaseReservation(reservation.reservationToken());
            } else {
                payments.refund(reservation);
            }
        } catch (RuntimeException error) {
            log.error("Could not close reservation {} of cancelled event {}", reservation.id(), event.getId(), error);
        }
    }
}
