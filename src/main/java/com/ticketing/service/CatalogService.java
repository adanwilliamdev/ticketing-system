package com.ticketing.service;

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

    private final EventRepository events;
    private final TicketRepository tickets;

    public CatalogService(EventRepository events, TicketRepository tickets) {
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

    /** Só os assentos ocupados: é o que o mapa precisa para se atualizar, com muito menos dados. */
    @Transactional(readOnly = true)
    public Map<String, TicketStatus> unavailableSeats(long eventId) {
        getEvent(eventId);
        Map<String, TicketStatus> seats = new TreeMap<>();
        tickets.findByEventIdAndStatusNot(eventId, TicketStatus.AVAILABLE)
                .forEach(ticket -> seats.put(ticket.getSeatNumber(), ticket.getStatus()));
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
