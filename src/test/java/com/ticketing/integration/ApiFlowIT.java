package com.ticketing.integration;

import com.ticketing.security.AccountService;
import org.springframework.http.MediaType;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.domain.Event;
import com.ticketing.domain.PaymentStatus;
import com.ticketing.domain.ReservationStatus;
import com.ticketing.domain.TicketStatus;
import com.ticketing.dto.PaymentResponse;
import com.ticketing.dto.ReservationResponse;
import com.ticketing.dto.SeatResponse;
import com.ticketing.integration.Concurrent.Outcome;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Testes pela camada HTTP: serialização, validação, códigos de status e a mesma garantia de concorrência. */
class ApiFlowIT extends AbstractIntegrationTest {

    @Autowired
    TestRestTemplate http;

    private static final String PASSWORD = "senha-de-teste";

    /** Cria a conta direto no serviço (sem o limite de cadastro por IP) e devolve um cliente autenticado. */
    private TestRestTemplate as(String email) {
        accounts.register(email, PASSWORD);
        return http.withBasicAuth(email, PASSWORD);
    }

    @Autowired
    AccountService accounts;

    private static Map<String, Object> reservationBody(Event event, String seat, String email) {
        return Map.of("eventId", event.getId(), "seatNumber", seat, "userEmail", email);
    }

    @Test
    void seatStatusListsOnlyTakenSeatsAndRevalidates() {
        Event event = createEvent(3);
        as("mapa@test.com").postForEntity("/api/reservations",
                reservationBody(event, seat(2), "mapa@test.com"), String.class);
        String url = "/api/events/" + event.getId() + "/seats/status";

        ResponseEntity<String> first = http.getForEntity(url, String.class);
        assertThat(first.getBody()).isEqualTo("{\"" + seat(2) + "\":\"RESERVED\"}");

        HttpHeaders headers = new HttpHeaders();
        headers.setIfNoneMatch(first.getHeaders().getETag());
        ResponseEntity<String> again = http.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);
    }

    @Test
    void draftEventsAreNotVisible() {
        Event event = createEvent(2);
        jdbc.update("update events set status = 'DRAFT'");

        for (String path : List.of("/api/events/" + event.getId(), "/api/events/" + event.getId() + "/seats",
                "/events/" + event.getId())) {
            assertThat(http.getForEntity(path, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void concurrentHttpRequestsForTheSameSeatYieldOneCreatedAndTheRestBadRequest() throws Exception {
        Event event = createEvent(5);

        TestRestTemplate buyer = as("buyer@test.com");

        List<Outcome<HttpStatus>> results = Concurrent.run(20, i -> () -> {
            ResponseEntity<String> response = buyer.postForEntity("/api/reservations",
                    reservationBody(event, seat(1), "user" + i + "@test.com"), String.class);
            return HttpStatus.valueOf(response.getStatusCode().value());
        });

        assertThat(results).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(results).filteredOn(o -> o.value() == HttpStatus.CREATED).hasSize(1);
        assertThat(results).filteredOn(o -> o.value() == HttpStatus.BAD_REQUEST).hasSize(19);
        assertThat(countWhere("reservations", "ACTIVE")).isEqualTo(1);
    }

    @Test
    void fullPurchaseFlowReserveThenPayThenIdempotentRetry() {
        TestRestTemplate buyer = as("buyer@test.com");
        Event event = createEvent(3);

        ResponseEntity<ReservationResponse> reserved = buyer.postForEntity("/api/reservations",
                reservationBody(event, seat(2), "buyer@test.com"), ReservationResponse.class);
        assertThat(reserved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String token = reserved.getBody().reservationToken();
        assertThat(token).isNotBlank();
        assertThat(reserved.getBody().status()).isEqualTo(ReservationStatus.ACTIVE);

        Map<String, Object> payment = Map.of("reservationToken", token, "paymentMethod", "PIX",
                "idempotencyKey", UUID.randomUUID().toString());
        ResponseEntity<PaymentResponse> paid = buyer.postForEntity("/api/payments", payment, PaymentResponse.class);
        assertThat(paid.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(paid.getBody().status()).isEqualTo(PaymentStatus.COMPLETED);

        // Reenvio com a mesma chave (ex.: timeout no cliente): mesmo resultado e nenhuma cobrança nova.
        ResponseEntity<String> retry = buyer.postForEntity("/api/payments", payment, String.class);
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(gateway.attempts()).isEqualTo(1);

        assertThat(buyer.getForObject("/api/reservations/" + token, ReservationResponse.class).status())
                .isEqualTo(ReservationStatus.COMPLETED);

        SeatResponse[] seats = buyer.getForObject("/api/events/" + event.getId() + "/seats", SeatResponse[].class);
        assertThat(seats).filteredOn(s -> s.seatNumber().equals(seat(2)))
                .singleElement().extracting(SeatResponse::status).isEqualTo(TicketStatus.SOLD);

        // Assento vendido não pode mais ser reservado.
        ResponseEntity<String> again = buyer.postForEntity("/api/reservations",
                reservationBody(event, seat(2), "late@test.com"), String.class);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void invalidRequestsAreRejectedWithoutTouchingState() {
        TestRestTemplate buyer = as("buyer@test.com");
        Event event = createEvent(2);

        ResponseEntity<String> noSeat = buyer.postForEntity("/api/reservations",
                Map.of("eventId", event.getId(), "userEmail", "a@test.com"), String.class);
        assertThat(noSeat.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> unknownEvent = buyer.postForEntity("/api/reservations",
                Map.of("eventId", 999999, "seatNumber", seat(1)), String.class);
        assertThat(unknownEvent.getStatusCode().is4xxClientError()).isTrue();

        ResponseEntity<String> unknownToken = buyer.getForEntity("/api/reservations/does-not-exist", String.class);
        assertThat(unknownToken.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(count("reservations")).isZero();
        assertThat(availableTickets(event)).isEqualTo(2);
    }

    @Test
    void expirationEndpointRequiresTheSecretAndReleasesExpiredReservations() {
        Event event = createEvent(2);
        String token = as("a@test.com").postForEntity("/api/reservations", reservationBody(event, seat(1), "a@test.com"),
                ReservationResponse.class).getBody().reservationToken();
        expire(token);

        ResponseEntity<String> denied = http.getForEntity("/internal/expire-reservations", String.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(reservationStatus(token)).isEqualTo("ACTIVE");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth("test-secret");
        ResponseEntity<Map> released = http.exchange("/internal/expire-reservations", HttpMethod.GET,
                new HttpEntity<>(headers), Map.class);
        assertThat(released.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(released.getBody()).containsEntry("released", 1);
        assertThat(reservationStatus(token)).isEqualTo("CANCELLED");
        assertThat(availableTickets(event)).isEqualTo(2);
    }

    @Test
    void healthEndpointIsUpWithRealPostgresAndRedis() {
        ResponseEntity<String> health = http.getForEntity("/api/actuator/health", String.class);

        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"UP\"");
    }

    @Test
    void anonymousAndOtherUsersCannotTouchAReservation() {
        Event event = createEvent(2);
        assertThat(http.postForEntity("/api/reservations", reservationBody(event, seat(1), "x@test.com"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String token = as("owner@test.com").postForEntity("/api/reservations",
                reservationBody(event, seat(1), "owner@test.com"), ReservationResponse.class).getBody()
                .reservationToken();

        assertThat(as("intruder@test.com").getForEntity("/api/reservations/" + token, String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void formPostWithoutCsrfTokenIsForbidden() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

        ResponseEntity<String> response = http.postForEntity("/register",
                new HttpEntity<>("email=a%40test.com&password=12345678", headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(count("accounts")).isZero();
    }
}
