package com.ticketing.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketing.domain.Event;
import com.ticketing.domain.EventStatus;
import com.ticketing.domain.ReservationStatus;
import com.ticketing.repository.EventRepository;
import com.ticketing.repository.ReservationRepository;
import com.ticketing.repository.ReservationView;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class CancellationServiceTest {

    @Test
    void failuresInFirstPageDoNotBlockTheNext() {
        EventRepository events = mock(EventRepository.class);
        ReservationRepository reservations = mock(ReservationRepository.class);
        PaymentService payments = mock(PaymentService.class);
        Event event = mock(Event.class);
        when(event.getId()).thenReturn(1L);
        when(events.findByStatus(EventStatus.CANCELLED)).thenReturn(List.of(event));
        List<ReservationView> first = LongStream.rangeClosed(1, 100).mapToObj(CancellationServiceTest::view).toList();
        when(reservations.findViewsByEventAfter(eq(1L), any(), eq(0L), any())).thenReturn(first);
        when(reservations.findViewsByEventAfter(eq(1L), any(), eq(100L), any())).thenReturn(List.of(view(101)));
        when(payments.refund(any())).thenThrow(new IllegalStateException("gateway"));

        new CancellationService(events, reservations, mock(ReservationService.class), payments)
                .processCancelledEvents();

        verify(payments, times(101)).refund(any());
    }

    private static ReservationView view(long id) {
        return new ReservationView(id, "t" + id, 1L, id, "u", "u@example.com", null,
                ReservationStatus.COMPLETED, "Evento", null, "A001");
    }
}
