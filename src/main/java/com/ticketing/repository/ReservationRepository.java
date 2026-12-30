package com.ticketing.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import com.ticketing.domain.Reservation;
import com.ticketing.domain.ReservationStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    String VIEW_SELECT = "select new com.ticketing.repository.ReservationView("
            + "r.id, r.reservationToken, r.eventId, r.ticketId, r.userId, r.userEmail, r.expiresAt, r.status, "
            + "e.name, e.price, t.seatNumber) "
            + "from Reservation r, Event e, Ticket t where e.id = r.eventId and t.id = r.ticketId ";

    @Query(VIEW_SELECT + "and r.reservationToken = :token")
    Optional<ReservationView> findViewByToken(@Param("token") String token);

    @Query(VIEW_SELECT + "and r.status = com.ticketing.domain.ReservationStatus.ACTIVE and r.expiresAt < :now "
            + "and not exists (select p.id from Payment p where p.reservationId = r.id "
            + "and p.status = com.ticketing.domain.PaymentStatus.PENDING) "
            + "order by r.expiresAt")
    List<ReservationView> findExpiredActive(@Param("now") LocalDateTime now, Pageable page);

    @Query(VIEW_SELECT + "and r.userId = :userId order by r.id desc")
    List<ReservationView> findViewsByUser(@Param("userId") String userId, Pageable page);

    @Query(VIEW_SELECT + "and r.eventId = :eventId and r.status in :statuses order by r.id")
    List<ReservationView> findViewsByEvent(@Param("eventId") Long eventId,
            @Param("statuses") List<ReservationStatus> statuses, Pageable page);

    /** Paginação por cursor: itens que falham não impedem o avanço para os seguintes. */
    @Query(VIEW_SELECT + "and r.eventId = :eventId and r.status in :statuses and r.id > :afterId order by r.id")
    List<ReservationView> findViewsByEventAfter(@Param("eventId") Long eventId,
            @Param("statuses") List<ReservationStatus> statuses, @Param("afterId") Long afterId, Pageable page);

    /** Marca a entrada uma única vez; 0 significa ingresso já usado ou não pago. */
    @Transactional
    @Modifying
    @Query("update Reservation r set r.checkedInAt = :now where r.id = :id and r.checkedInAt is null "
            + "and r.status = com.ticketing.domain.ReservationStatus.COMPLETED")
    int checkIn(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") Long id);

    @Query(VIEW_SELECT + "and r.id = :id")
    Optional<ReservationView> findViewById(@Param("id") Long id);

    long countByUserIdAndStatusAndExpiresAtAfter(String userId, ReservationStatus status, LocalDateTime now);

    long countByClientIpAndStatusAndExpiresAtAfter(String clientIp, ReservationStatus status, LocalDateTime now);

    /** Lock até o fim da transação: impede que requisições paralelas furem o limite de reservas. */
    @Query(value = "select count(*) from (select pg_advisory_xact_lock(hashtext(:key))) as l", nativeQuery = true)
    long lockForLimit(@Param("key") String key);

    boolean existsByTicketIdAndStatus(Long ticketId, ReservationStatus status);
}
