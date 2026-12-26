package com.ticketing.api;

import com.ticketing.exception.ErrorCode;
import com.ticketing.dto.EventResponse;
import com.ticketing.dto.SeatResponse;
import com.ticketing.exception.ResourceNotFoundException;
import com.ticketing.mapper.Mappers;
import com.ticketing.service.CatalogService;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import com.ticketing.domain.TicketStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.util.DigestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
public class EventController {

    private final CatalogService catalog;

    public EventController(CatalogService catalog) {
        this.catalog = catalog;
    }

    /** Eventos publicados com ingressos disponíveis. */
    @GetMapping
    public List<EventResponse> listEvents() {
        return catalog.listAvailableEvents().stream().map(Mappers::toEventResponse).toList();
    }

    @GetMapping("/{id}")
    public EventResponse getEvent(@PathVariable("id") long id) {
        requirePositive(id);
        return Mappers.toEventResponse(catalog.getEvent(id));
    }

    /** Mapa de assentos com o status atual de cada um. */
    @GetMapping("/{id}/seats")
    public List<SeatResponse> listSeats(@PathVariable("id") long id) {
        requirePositive(id);
        return catalog.listSeats(id).stream().map(Mappers::toSeatResponse).toList();
    }

    /**
     * Assentos ocupados (os ausentes estão livres). Com ETag: se nada mudou desde a última consulta,
     * a resposta é 304 sem corpo.
     */
    @GetMapping("/{id}/seats/status")
    public ResponseEntity<Map<String, TicketStatus>> seatStatus(@PathVariable("id") long id) {
        requirePositive(id);
        Map<String, TicketStatus> seats = catalog.unavailableSeats(id);
        String etag = DigestUtils.md5DigestAsHex(seats.toString().getBytes(StandardCharsets.UTF_8));
        // "no-cache" permite ao navegador guardar a resposta e revalidar com If-None-Match.
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).eTag(etag).body(seats);
    }

    private static void requirePositive(long id) {
        if (id <= 0) {
            throw new ResourceNotFoundException(ErrorCode.EVENT_NOT_FOUND);
        }
    }
}
