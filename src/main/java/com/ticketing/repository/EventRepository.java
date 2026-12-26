package com.ticketing.repository;

import java.time.LocalDateTime;
import com.ticketing.domain.Event;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    Optional<Event> findByIdForUpdate(@Param("id") Long id);

    /** Publicados e ainda não iniciados, inclusive os esgotados (vitrine das páginas). */
    @Query("select e from Event e where e.status = com.ticketing.domain.EventStatus.PUBLISHED "
            + "and e.startDateTime > :now "
            + "order by e.startDateTime, e.id")
    List<Event> findUpcoming(@Param("now") LocalDateTime now);

    @Query("select e from Event e where e.availableTickets > 0 and e.status = com.ticketing.domain.EventStatus.PUBLISHED "
            + "and e.startDateTime > :now "
            + "order by e.startDateTime, e.id")
    List<Event> findAvailable(@Param("now") LocalDateTime now);
}
