package com.ticketing.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.domain.Event;
import com.ticketing.domain.PaymentMethod;
import com.ticketing.dto.PaymentRequest;
import com.ticketing.service.AdminService;
import com.ticketing.service.CancellationService;
import com.ticketing.service.PaymentService;
import com.ticketing.service.ReservationService;
import com.ticketing.service.TicketCodeService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AdminFlowIT extends AbstractIntegrationTest {

    @Autowired AdminService admin;
    @Autowired ReservationService reservations;
    @Autowired PaymentService payments;
    @Autowired CancellationService cancellations;
    @Autowired TicketCodeService codes;

    private long buy(Event event) {
        String token = reserveAs(reservations, event, seat(1), "a@test.com").reservationToken();
        payments.processPayment(new PaymentRequest(token, PaymentMethod.PIX, UUID.randomUUID().toString()));
        return reservations.getReservationByToken(token).id();
    }

    @Test
    void ticketEntersOnlyOnce() {
        String code = codes.code(buy(createEvent(2)));

        assertThat(admin.checkIn(code)).startsWith("Entrada liberada");
        assertThat(admin.checkIn(code)).isEqualTo("Ingresso já utilizado.");
    }

    @Test
    void cancellingAnEventRefundsAndInvalidatesTickets() {
        Event event = createEvent(2);
        long id = buy(event);

        admin.cancelEvent(event.getId());
        cancellations.processCancelledEvents();
        cancellations.processCancelledEvents();

        assertThat(countWhere("payments", "REFUNDED")).isEqualTo(1);
        assertThat(countWhere("reservations", "CANCELLED")).isEqualTo(1);
        assertThat(admin.checkIn(codes.code(id))).isEqualTo("Ingresso sem validade.");
    }
}
