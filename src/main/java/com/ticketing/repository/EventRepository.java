package com.ticketing.repository;

import org.springframework.data.jpa.repository.Modifying;
import java.time.LocalDateTime;
import com.ticketing.domain.Event;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, Long> {

    /** Publicados e ainda não iniciados, inclusive os esgotados (vitrine das páginas). */
    @Query("select e from Event e where e.status = com.ticketing.domain.EventStatus.PUBLISHED "
            + "and e.startDateTime > :now "
            + "order by e.startDateTime, e.id")
    List<Event> findUpcoming(@Param("now") LocalDateTime now);

    @Query("select e from Event e where e.availableTickets > 0 and e.status = com.ticketing.domain.EventStatus.PUBLISHED "
            + "and e.startDateTime > :now "
            + "order by e.startDateTime, e.id")
    List<Event> findAvailable(@Param("now") LocalDateTime now);

    /** Baixa atômica da vaga: o lock da linha do evento só existe daqui até o COMMIT. */
    @Modifying(flushAutomatically = true)
    @Query("update Event e set e.availableTickets = e.availableTickets - 1, e.version = e.version + 1 "
            + "where e.id = :id and e.availableTickets > 0 "
            + "and e.status = com.ticketing.domain.EventStatus.PUBLISHED and e.startDateTime > :now")
    int takeSeat(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true)
    @Query("update Event e set e.availableTickets = e.availableTickets + 1, e.version = e.version + 1 where e.id = :id")
    int returnSeat(@Param("id") Long id);

    List<Event> findByStatus(com.ticketing.domain.EventStatus status);
}
