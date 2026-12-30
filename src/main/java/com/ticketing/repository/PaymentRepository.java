package com.ticketing.repository;

import com.ticketing.domain.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;
import com.ticketing.domain.Payment;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    Optional<Payment> findFirstByReservationIdOrderByIdDesc(Long reservationId);

    List<Payment> findByStatusAndReviewRequiredTrue(PaymentStatus status);

    Optional<Payment> findByPaymentId(String paymentId);

    boolean existsByReservationIdAndStatus(Long reservationId, PaymentStatus status);

    List<Payment> findByStatusAndCreatedAtBeforeAndIdGreaterThanOrderById(PaymentStatus status, LocalDateTime before,
            Long afterId, org.springframework.data.domain.Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.paymentId = :paymentId")
    Optional<Payment> findByPaymentIdForUpdate(@Param("paymentId") String paymentId);
}
