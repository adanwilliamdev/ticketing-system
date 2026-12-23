package com.ticketing.integration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.domain.Event;
import com.ticketing.dto.ReservationResponse;
import com.ticketing.exception.BusinessException;
import com.ticketing.integration.Concurrent.Outcome;
import com.ticketing.service.ReservationService;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Garante, contra Postgres e Redis reais, que nunca há venda duplicada de assento nem contador de vagas torto. */
class ReservationConcurrencyIT extends AbstractIntegrationTest {

    @Autowired
    ReservationService reservationService;

    @Test
    void onlyOneThreadWinsWhenManyReserveTheSameSeat() throws Exception {
        Event event = createEvent(10);

        List<Outcome<ReservationResponse>> results = Concurrent.run(40,
                i -> () -> reserveAs(reservationService, event, seat(1), "user" + i + "@test.com"));

        assertThat(results).filteredOn(Outcome::succeeded).hasSize(1);
        // Quem perde recebe um erro de negócio (HTTP 400), nunca uma exceção inesperada de banco/lock.
        assertThat(results).filteredOn(o -> !o.succeeded())
                .hasSize(39)
                .allSatisfy(o -> assertThat(o.error()).isInstanceOf(BusinessException.class));

        assertThat(count("reservations")).isEqualTo(1);
        assertThat(countWhere("reservations", "ACTIVE")).isEqualTo(1);
        assertThat(ticketStatus(event, seat(1))).isEqualTo("RESERVED");
        assertThat(availableTickets(event)).isEqualTo(9);
    }

    @Test
    void differentSeatsAreReservedInParallelAndTheCounterStaysExact() throws Exception {
        Event event = createEvent(50);

        List<Outcome<ReservationResponse>> results = Concurrent.run(30,
                i -> () -> reserveAs(reservationService, event, seat(i + 1), "user" + i + "@test.com"));

        assertThat(results).allSatisfy(o -> assertThat(o.error()).isNull());
        Set<String> tokens = results.stream().map(o -> o.value().reservationToken()).collect(Collectors.toSet());
        assertThat(tokens).as("tokens únicos").hasSize(30);

        assertThat(countWhere("reservations", "ACTIVE")).isEqualTo(30);
        assertThat(availableTickets(event)).isEqualTo(20);
        assertThat(jdbc.queryForObject("select count(*) from tickets where event_id = ? and status = 'RESERVED'",
                Integer.class, event.getId())).isEqualTo(30);
    }

    @Test
    void neverSellsMoreThanTheCapacity() throws Exception {
        Event event = createEvent(5);

        // 15 threads disputando 5 assentos: 3 threads por assento.
        List<Outcome<ReservationResponse>> results = Concurrent.run(15,
                i -> () -> reserveAs(reservationService, event, seat(i % 5 + 1), "user" + i + "@test.com"));

        assertThat(results).filteredOn(Outcome::succeeded).hasSize(5);
        assertThat(results).filteredOn(o -> !o.succeeded())
                .hasSize(10)
                .allSatisfy(o -> assertThat(o.error()).isInstanceOf(BusinessException.class));

        assertThat(countWhere("reservations", "ACTIVE")).isEqualTo(5);
        assertThat(availableTickets(event)).isZero();
    }

    @Test
    void releasedSeatCanBeReservedAgain() {
        Event event = createEvent(3);

        String first = reserveAs(reservationService, event, seat(1), "a@test.com")
                .reservationToken();
        assertThat(availableTickets(event)).isEqualTo(2);

        reservationService.releaseReservation(first);

        assertThat(reservationStatus(first)).isEqualTo("CANCELLED");
        assertThat(ticketStatus(event, seat(1))).isEqualTo("AVAILABLE");
        assertThat(availableTickets(event)).isEqualTo(3);

        String second = reserveAs(reservationService, event, seat(1), "b@test.com")
                .reservationToken();
        assertThat(reservationStatus(second)).isEqualTo("ACTIVE");
        assertThat(availableTickets(event)).isEqualTo(2);
    }

    @Test
    void expirationReleasesOnlyExpiredReservations() {
        Event event = createEvent(5);
        String expiredA = reserveAs(reservationService, event, seat(1), "a@test.com")
                .reservationToken();
        String expiredB = reserveAs(reservationService, event, seat(2), "b@test.com")
                .reservationToken();
        String stillValid = reserveAs(reservationService, event, seat(3), "c@test.com")
                .reservationToken();
        expire(expiredA);
        expire(expiredB);

        int processed = reservationService.expireReservations();

        assertThat(processed).isEqualTo(2);
        assertThat(reservationStatus(expiredA)).isEqualTo("CANCELLED");
        assertThat(reservationStatus(expiredB)).isEqualTo("CANCELLED");
        assertThat(reservationStatus(stillValid)).isEqualTo("ACTIVE");
        assertThat(ticketStatus(event, seat(1))).isEqualTo("AVAILABLE");
        assertThat(ticketStatus(event, seat(3))).isEqualTo("RESERVED");
        assertThat(availableTickets(event)).isEqualTo(4);
    }

    @Test
    void cancelAndExpirationRacingNeverGiveBackTheSeatTwice() throws Exception {
        Event event = createEvent(10);
        String token = reserveAs(reservationService, event, seat(1), "a@test.com")
                .reservationToken();
        expire(token);
        assertThat(availableTickets(event)).isEqualTo(9);

        // Metade cancela manualmente, metade roda o job de expiração, todos ao mesmo tempo.
        List<Outcome<Object>> results = Concurrent.run(12, i -> () -> {
            if (i % 2 == 0) {
                reservationService.releaseReservation(token);
            } else {
                reservationService.expireReservations();
            }
            return null;
        });

        assertThat(results).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(reservationStatus(token)).isEqualTo("CANCELLED");
        assertThat(ticketStatus(event, seat(1))).isEqualTo("AVAILABLE");
        // Se o assento fosse devolvido duas vezes, aqui haveria 11 vagas num evento de 10.
        assertThat(availableTickets(event)).isEqualTo(10);
    }

    @Test
    void deadlineIsExtendedOnlyOnceAndNeverShortened() {
        Event event = createEvent(2);
        var created = reserveAs(reservationService, event, seat(1), "a@test.com");
        String token = created.reservationToken();

        // Com mais de 5 minutos restantes, confirmar não reduz o prazo.
        assertThat(reservationService.confirmReservation(token).timeRemainingSeconds()).isGreaterThan(8 * 60);

        jdbc.update("update reservations set expires_at = (now() at time zone 'utc') + interval '1 minute'");
        assertThat(reservationService.confirmReservation(token).timeRemainingSeconds()).isGreaterThan(4 * 60);

        jdbc.update("update reservations set expires_at = (now() at time zone 'utc') + interval '1 minute'");
        assertThat(reservationService.confirmReservation(token).timeRemainingSeconds()).isLessThanOrEqualTo(60);
    }

    @Test
    void startedEventsDoNotAcceptReservations() {
        Event event = createEvent(2);
        jdbc.update("update events set start_date_time = (now() at time zone 'utc') - interval '1 hour'");

        assertThatThrownBy(() -> reserveAs(reservationService, event, seat(1), "a@test.com"))
                .isInstanceOf(BusinessException.class);
        assertThat(count("reservations")).isZero();
    }

    @Test
    void unpublishedEventsDoNotAcceptReservations() {
        Event event = createEvent(2);
        jdbc.update("update events set status = 'DRAFT'");

        assertThatThrownBy(() -> reserveAs(reservationService, event, seat(1), "a@test.com"))
                .isInstanceOf(BusinessException.class);
        assertThat(count("reservations")).isZero();
    }

    @Test
    void parallelRequestsCannotExceedTheActiveLimitPerUser() throws Exception {
        Event event = createEvent(20);

        Concurrent.run(12, i -> () -> reservationService.createReservation(
                reservationRequest(event, seat(i + 1), "a@test.com"), "1", "a@test.com", "10.0.0.1"));

        assertThat(countWhere("reservations", "ACTIVE")).isEqualTo(4);
    }

    @Test
    void manyAccountsOnTheSameIpShareTheIpLimit() throws Exception {
        Event event = createEvent(20);

        Concurrent.run(15, i -> () -> reservationService.createReservation(
                reservationRequest(event, seat(i + 1), "u@test.com"), "user" + i, "u@test.com", "10.0.0.2"));

        assertThat(countWhere("reservations", "ACTIVE")).isEqualTo(8);
    }
}
