package com.ticketing.service;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.ticketing.exception.ErrorCode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import com.ticketing.domain.Event;
import com.ticketing.domain.EventStatus;
import com.ticketing.domain.Ticket;
import com.ticketing.domain.TicketStatus;
import com.ticketing.exception.ResourceNotFoundException;
import com.ticketing.repository.EventRepository;
import com.ticketing.repository.TicketRepository;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Consultas de catálogo: lista de eventos e mapa de assentos. */
@Service
public class CatalogService {

    private static final Logger log = LoggerFactory.getLogger(CatalogService.class);

    private final EventRepository events;
    private final TicketRepository tickets;

    private final StringRedisTemplate redis;
    private final long cacheMs;

    public CatalogService(EventRepository events, TicketRepository tickets, StringRedisTemplate redis,
                          @Value("${ticketing.seat-cache-ms:3000}") long cacheMs) {
        this.redis = redis;
        this.cacheMs = cacheMs;
        this.events = events;
        this.tickets = tickets;
    }

    @Transactional(readOnly = true)
    public List<Event> listAvailableEvents() {
        return events.findAvailable(LocalDateTime.now(ZoneOffset.UTC));
    }

    @Transactional(readOnly = true)
    public List<Event> listUpcomingEvents() {
        return events.findUpcoming(LocalDateTime.now(ZoneOffset.UTC));
    }

    /**
     * Só os assentos ocupados. Cache curto no Redis para que muitas abas abertas não batam no banco; se o
     * Redis falhar, lê do banco.
     */
    public Map<String, TicketStatus> unavailableSeats(long eventId) {
        String key = "seats:" + eventId;
        Map<String, TicketStatus> seats = new TreeMap<>();
        if (cacheMs > 0) {
            try {
                String cached = redis.opsForValue().get(key);
                if (cached != null) {
                    cached.lines().forEach(line -> {
                        int split = line.lastIndexOf('=');
                        seats.put(line.substring(0, split), TicketStatus.valueOf(line.substring(split + 1)));
                    });
                    return seats;
                }
            } catch (RuntimeException error) {
                log.warn("Seat cache unavailable: {}", error.getMessage());
                seats.clear();
            }
        }
        getEvent(eventId);
        tickets.findByEventIdAndStatusNot(eventId, TicketStatus.AVAILABLE)
                .forEach(ticket -> seats.put(ticket.getSeatNumber(), ticket.getStatus()));
        if (cacheMs > 0) {
            try {
                StringBuilder value = new StringBuilder();
                seats.forEach((seat, status) -> value.append(seat).append('=').append(status.name()).append('\n'));
                redis.opsForValue().set(key, value.toString(), Duration.ofMillis(cacheMs));
            } catch (RuntimeException error) {
                log.warn("Seat cache unavailable: {}", error.getMessage());
            }
        }
        return seats;
    }

    @Transactional(readOnly = true)
    public Event getEvent(long eventId) {
        // Rascunhos respondem como inexistentes, para não revelar eventos ainda não publicados.
        return events.findById(eventId)
                .filter(event -> event.getStatus() != EventStatus.DRAFT)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.EVENT_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<Ticket> listSeats(long eventId) {
        getEvent(eventId);
        return tickets.findByEventIdOrderByIdAsc(eventId);
    }
}
