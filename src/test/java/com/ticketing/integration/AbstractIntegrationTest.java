package com.ticketing.integration;

import com.ticketing.dto.ReservationResponse;
import com.ticketing.service.ReservationService;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.ticketing.domain.Event;
import com.ticketing.domain.EventStatus;
import com.ticketing.domain.Ticket;
import com.ticketing.domain.TicketStatus;
import com.ticketing.dto.CreateReservationRequest;
import com.ticketing.repository.EventRepository;
import com.ticketing.repository.TicketRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;

/**
 * Base dos testes de integração: sobe a aplicação inteira contra PostgreSQL e Redis REAIS (Testcontainers).
 * As migrações do Flyway rodam de verdade, então os índices únicos parciais também são exercitados.
 *
 * <p>Os containers são singletons da JVM (iniciados uma vez e encerrados pelo Ryuk ao final), e o contexto
 * do Spring é reaproveitado entre as classes de teste. Job de expiração e seed ficam desligados para que
 * nada mude o estado por baixo do teste; a expiração é disparada explicitamente quando necessário.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ticketing.expiration.enabled=false",
                "ticketing.seed.enabled=false",
                "ticketing.cron-secret=test-secret",
                "ticketing.seat-cache-ms=0",
                "ticketing.ticket-secret=test-ticket-secret"
        })
@Import(TestGatewayConfig.class)
@AutoConfigureTestRestTemplate
abstract class AbstractIntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:15-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    protected StringRedisTemplate redis;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected EventRepository events;
    @Autowired
    protected TicketRepository tickets;
    @Autowired
    protected CountingPaymentGateway gateway;

    @BeforeEach
    void cleanState() {
        jdbc.execute("TRUNCATE TABLE accounts, payments, reservations, tickets, events RESTART IDENTITY CASCADE");
        gateway.reset();
        // Zera os contadores de limite entre os testes.
        redis.execute((RedisCallback<Object>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
    }

    /** Cria um evento publicado com {@code seats} assentos livres: S001, S002, ... */
    protected Event createEvent(int seats) {
        LocalDateTime start = LocalDateTime.now(ZoneOffset.UTC).plusDays(30);
        Event event = events.save(new Event("Evento de teste", "Criado pelo teste de integração", start,
                start.plusHours(3), "Arena", seats, new BigDecimal("100.00"), EventStatus.PUBLISHED));

        List<Ticket> seatList = new ArrayList<>();
        for (int i = 1; i <= seats; i++) {
            seatList.add(new Ticket(event.getId(), seat(i), "Geral", "Row 1", TicketStatus.AVAILABLE));
        }
        tickets.saveAll(seatList);
        return event;
    }

    protected static String seat(int number) {
        return String.format("S%03d", number);
    }

    protected static CreateReservationRequest reservationRequest(Event event, String seatNumber, String email) {
        return new CreateReservationRequest(event.getId(), seatNumber);
    }

    /** Reserva em nome de um usuário fictício; cada e-mail vale como um usuário e um IP distintos. */
    protected ReservationResponse reserveAs(ReservationService service, Event event, String seatNumber,
                                            String email) {
        return service.createReservation(reservationRequest(event, seatNumber, email), email, email, email);
    }

    // ---- consultas diretas ao banco: verificam o estado persistido, não o que o serviço devolveu ----

    protected int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    protected int countWhere(String table, String status) {
        return jdbc.queryForObject("select count(*) from " + table + " where status = ?", Integer.class, status);
    }

    protected int availableTickets(Event event) {
        return jdbc.queryForObject("select available_tickets from events where id = ?", Integer.class, event.getId());
    }

    protected String ticketStatus(Event event, String seatNumber) {
        return jdbc.queryForObject("select status from tickets where event_id = ? and seat_number = ?",
                String.class, event.getId(), seatNumber);
    }

    protected String reservationStatus(String token) {
        return jdbc.queryForObject("select status from reservations where reservation_token = ?", String.class,
                token);
    }

    /** Faz a reserva vencer, sem esperar o timeout real (usa o relógio do próprio banco, em UTC). */
    protected void expire(String token) {
        jdbc.update("update reservations set expires_at = (now() at time zone 'utc') - interval '1 minute' "
                + "where reservation_token = ?", token);
    }
}
