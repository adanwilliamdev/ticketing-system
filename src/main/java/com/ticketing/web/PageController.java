package com.ticketing.web;

import com.ticketing.service.TicketCodeService;
import com.ticketing.exception.ErrorCode;
import com.ticketing.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.ticketing.domain.PaymentMethod;
import com.ticketing.domain.ReservationStatus;
import com.ticketing.dto.CreateReservationRequest;
import com.ticketing.dto.PaymentRequest;
import com.ticketing.dto.ReservationResponse;
import com.ticketing.dto.SeatResponse;
import com.ticketing.exception.ResourceNotFoundException;
import com.ticketing.exception.TicketingException;
import com.ticketing.mapper.Mappers;
import com.ticketing.service.CatalogService;
import com.ticketing.service.PaymentService;
import com.ticketing.service.ReservationService;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Páginas HTML: lista de eventos, mapa de assentos e reserva (contagem regressiva + pagamento). */
@Controller
public class PageController {

    private final CatalogService catalog;
    private final ReservationService reservations;
    private final PaymentService payments;
    private final Validator validator;
    private final TicketCodeService codes;

    public PageController(CatalogService catalog, ReservationService reservations, PaymentService payments,
                          Validator validator, TicketCodeService codes) {
        this.codes = codes;
        this.catalog = catalog;
        this.reservations = reservations;
        this.payments = payments;
        this.validator = validator;
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("events", catalog.listUpcomingEvents().stream().map(Mappers::toEventResponse).toList());
        return "events/list";
    }

    @GetMapping("/my-tickets")
    public String myTickets(@AuthenticationPrincipal AccountPrincipal me, Model model) {
        model.addAttribute("reservations", reservations.listForUser(me.userId()));
        return "reservations/list";
    }

    @GetMapping("/events/{id:\\d+}")
    public String event(@PathVariable("id") long id, Model model) {
        if (id <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        try {
            model.addAttribute("event", Mappers.toEventResponse(catalog.getEvent(id)));
            model.addAttribute("sections", groupBySection(catalog.listSeats(id).stream().map(Mappers::toSeatResponse).toList()));
        } catch (ResourceNotFoundException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
        return "events/detail";
    }

    @PostMapping("/events/{id:\\d+}/reserve")
    public String reserve(@PathVariable("id") long id,
                          @RequestParam(name = "seatNumber", required = false) String seatNumber,
                          @AuthenticationPrincipal AccountPrincipal me, HttpServletRequest servletRequest,
                          RedirectAttributes redirect) {
        redirect.addFlashAttribute("selectedSeat", seatNumber);

        CreateReservationRequest request = new CreateReservationRequest(id, seatNumber);
        if (!validator.validate(request).isEmpty()) {
            redirect.addFlashAttribute("reserveError", "Selecione um assento.");
            return "redirect:/events/" + id;
        }

        try {
            ReservationResponse reservation = reservations.createReservation(request, me.userId(),
                    me.email(), servletRequest.getRemoteAddr());
            return "redirect:/reservations/" + reservation.reservationToken();
        } catch (TicketingException ex) {
            redirect.addFlashAttribute("reserveError", ErrorMessages.translate(ex.code()));
            return "redirect:/events/" + id;
        }
    }

    @GetMapping("/reservations/{token}")
    public String reservation(@PathVariable("token") String token, @AuthenticationPrincipal AccountPrincipal me,
                              Model model) {
        ReservationResponse reservation;
        try {
            reservations.requireOwner(token, me.userId());
            reservation = reservations.getReservationResponseByToken(token);
        } catch (ResourceNotFoundException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
        boolean active = reservation.status() == ReservationStatus.ACTIVE;
        model.addAttribute("reservation", reservation);
        if (reservation.status() == ReservationStatus.COMPLETED) {
            long id = reservations.getReservationByToken(token).id();
            model.addAttribute("qrSvg", codes.qrSvg(id));
            model.addAttribute("ticketCode", codes.code(id));
        }
        boolean paymentPending = active && payments.isPaymentPending(token);
        model.addAttribute("active", active);
        model.addAttribute("paymentPending", paymentPending);
        model.addAttribute("expired", active && !paymentPending && reservation.timeRemainingSeconds() <= 0);
        model.addAttribute("canExtend", active
                && !reservations.isDeadlineExtended(reservations.getReservationByToken(token).id()));
        model.addAttribute("extendThresholdSeconds", ReservationService.CONFIRM_EXTENSION_MINUTES * 60);
        // Recusa descoberta depois, pela reconciliação: não há mensagem flash para mostrar.
        if (active && !model.containsAttribute("paymentError") && payments.lastPaymentFailed(token)) {
            model.addAttribute("paymentError", ErrorMessages.translate(ErrorCode.PAYMENT_DECLINED));
        }
        model.addAttribute("paymentMethods", PaymentMethod.values());
        // Cada tentativa usa uma chave nova; o banco impede duas cobranças em aberto na mesma reserva.
        model.addAttribute("idempotencyKey", UUID.randomUUID().toString());
        return "reservations/detail";
    }

    /** Consultado pela página enquanto há pagamento em processamento. */
    @GetMapping("/reservations/{token}/status")
    @ResponseBody
    public Map<String, Boolean> paymentStatus(@PathVariable("token") String token,
                                              @AuthenticationPrincipal AccountPrincipal me) {
        try {
            reservations.requireOwner(token, me.userId());
        } catch (ResourceNotFoundException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
        return Map.of("pending", payments.isPaymentPending(token));
    }

    @PostMapping("/reservations/{token}/extend")
    public String extend(@PathVariable("token") String token, @AuthenticationPrincipal AccountPrincipal me,
                         RedirectAttributes redirect) {
        try {
            reservations.requireOwner(token, me.userId());
            reservations.confirmReservation(token);
        } catch (TicketingException ex) {
            redirect.addFlashAttribute("extendError", ErrorMessages.translate(ex.code()));
        }
        return "redirect:/reservations/" + token;
    }

    @PostMapping("/reservations/{token}/pay")
    public String pay(@PathVariable("token") String token,
                      @RequestParam("paymentMethod") PaymentMethod paymentMethod,
                      @RequestParam("idempotencyKey") String idempotencyKey,
                      @AuthenticationPrincipal AccountPrincipal me,
                      RedirectAttributes redirect) {
        try {
            reservations.requireOwner(token, me.userId());
            PaymentRequest request = new PaymentRequest(token, paymentMethod, idempotencyKey);
            if (!validator.validate(request).isEmpty()) {
                redirect.addFlashAttribute("paymentError", "Não foi possível enviar o pagamento. Tente de novo.");
                return "redirect:/reservations/" + token;
            }
            payments.processPayment(request);
        } catch (TicketingException ex) {
            redirect.addFlashAttribute("paymentError", ErrorMessages.translate(ex.code()));
        }
        return "redirect:/reservations/" + token;
    }

    @PostMapping("/reservations/{token}/cancel")
    public String cancel(@PathVariable("token") String token, @AuthenticationPrincipal AccountPrincipal me,
                         RedirectAttributes redirect) {
        try {
            reservations.requireOwner(token, me.userId());
            boolean refused = reservations.releaseReservation(token)
                    == ReservationService.ReleaseResult.NOT_CANCELLED;
            redirect.addFlashAttribute(refused ? "cancelError" : "cancelled", true);
        } catch (TicketingException ex) {
            redirect.addFlashAttribute("cancelError", true);
        }
        return "redirect:/reservations/" + token;
    }

    private static Map<String, List<SeatResponse>> groupBySection(List<SeatResponse> seats) {
        Map<String, List<SeatResponse>> groups = new LinkedHashMap<>();
        for (SeatResponse seat : seats) {
            groups.computeIfAbsent(seat.section() == null ? "Geral" : seat.section(), k -> new java.util.ArrayList<>())
                    .add(seat);
        }
        return groups;
    }
}
