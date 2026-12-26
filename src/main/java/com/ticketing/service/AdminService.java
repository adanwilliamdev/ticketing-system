package com.ticketing.service;

import com.ticketing.domain.Event;
import com.ticketing.domain.EventCategory;
import com.ticketing.domain.EventStatus;
import com.ticketing.domain.ReservationStatus;
import com.ticketing.domain.Ticket;
import com.ticketing.domain.TicketStatus;
import com.ticketing.exception.ErrorCode;
import com.ticketing.exception.ResourceNotFoundException;
import com.ticketing.repository.EventRepository;
import com.ticketing.repository.ReservationRepository;
import com.ticketing.repository.ReservationView;
import com.ticketing.repository.TicketRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminService {

    private final EventRepository events;
    private final TicketRepository tickets;
    private final ReservationRepository reservations;
    private final TicketCodeService codes;

    public AdminService(EventRepository events, TicketRepository tickets, ReservationRepository reservations,
                        TicketCodeService codes) {
        this.events = events;
        this.tickets = tickets;
        this.reservations = reservations;
        this.codes = codes;
    }

    @Transactional(readOnly = true)
    public List<Event> listEvents() {
        return events.findAll(Sort.by(Sort.Direction.DESC, "id"));
    }

    /** Datas em UTC. Assentos: fileiras A-Z, numerados "A001". */
    @Transactional
    public void createEvent(String name, String description, String location, LocalDateTime start, int hours,
                            EventCategory category, BigDecimal price, int rows, int seatsPerRow) {
        if (name == null || name.isBlank() || name.length() > 255 || location.length() > 255
                || !start.isAfter(LocalDateTime.now(ZoneOffset.UTC)) || hours < 1 || hours > 240
                || price.signum() <= 0 || rows < 1 || rows > 26 || seatsPerRow < 1 || seatsPerRow > 100) {
            throw new IllegalArgumentException("Invalid event data");
        }
        Event event = new Event(name.trim(), description, start, start.plusHours(hours), location,
                rows * seatsPerRow, price, EventStatus.PUBLISHED);
        event.setCategory(category);
        Event saved = events.save(event);
        List<Ticket> seats = new ArrayList<>(rows * seatsPerRow);
        for (int row = 0; row < rows; row++) {
            char letter = (char) ('A' + row);
            for (int number = 1; number <= seatsPerRow; number++) {
                seats.add(new Ticket(saved.getId(), String.format("%c%03d", letter, number), "Geral",
                        "Row " + letter, TicketStatus.AVAILABLE));
            }
        }
        tickets.saveAll(seats);
    }

    /** Fecha as vendas na hora; reembolsos e liberações são feitos pelo job. */
    @Transactional
    public void cancelEvent(long eventId) {
        events.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.EVENT_NOT_FOUND))
                .cancel();
    }

    /** Valida o ingresso na entrada; cada um só entra uma vez. */
    public String checkIn(String code) {
        var id = codes.verify(code);
        if (id.isEmpty()) {
            return "Código inválido.";
        }
        ReservationView reservation = reservations.findViewById(id.getAsLong()).orElse(null);
        if (reservation == null || reservation.status() != ReservationStatus.COMPLETED
                || events.findById(reservation.eventId()).map(Event::getStatus).orElse(null) == EventStatus.CANCELLED) {
            return "Ingresso sem validade.";
        }
        if (reservations.checkIn(reservation.id(), LocalDateTime.now(ZoneOffset.UTC)) == 0) {
            return "Ingresso já utilizado.";
        }
        return "Entrada liberada: " + reservation.eventName() + ", assento " + reservation.seatNumber() + ".";
    }
}
