package com.ticketing.web;

import com.ticketing.config.TicketingProperties;
import com.ticketing.domain.EventCategory;
import com.ticketing.exception.TicketingException;
import com.ticketing.service.AdminService;
import com.ticketing.service.PaymentService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Painel administrativo. O acesso é restrito a ROLE_ADMIN no SecurityConfig. */
@Controller
@RequestMapping("/admin")
public class AdminPageController {

    private final AdminService admin;
    private final PaymentService payments;
    private final ZoneId zone;

    public AdminPageController(AdminService admin, PaymentService payments, TicketingProperties properties) {
        this.admin = admin;
        this.payments = payments;
        this.zone = ZoneId.of(properties.displayZone());
    }

    @GetMapping
    public String index(Model model) {
        model.addAttribute("events", admin.listEvents());
        model.addAttribute("reviews", payments.paymentsUnderReview());
        model.addAttribute("categories", EventCategory.values());
        return "admin/index";
    }

    @PostMapping("/events")
    public String create(@RequestParam("name") String name, @RequestParam("description") String description,
                         @RequestParam("location") String location,
                         @RequestParam("start") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime start,
                         @RequestParam("hours") int hours, @RequestParam("category") EventCategory category,
                         @RequestParam("price") BigDecimal price, @RequestParam("rows") int rows,
                         @RequestParam("seatsPerRow") int seatsPerRow, RedirectAttributes redirect) {
        try {
            LocalDateTime utc = start.atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            admin.createEvent(name, description, location, utc, hours, category, price, rows, seatsPerRow);
            redirect.addFlashAttribute("message", "Evento criado.");
        } catch (IllegalArgumentException invalid) {
            redirect.addFlashAttribute("message", "Dados inválidos. Confira a data (futura), o preço e os assentos.");
        }
        return "redirect:/admin";
    }

    @PostMapping("/events/{id:\\d+}/cancel")
    public String cancel(@PathVariable("id") long id, RedirectAttributes redirect) {
        admin.cancelEvent(id);
        redirect.addFlashAttribute("message", "Evento cancelado. Os reembolsos serão processados em instantes.");
        return "redirect:/admin";
    }

    @PostMapping("/payments/{paymentId}/resolve")
    public String resolve(@PathVariable("paymentId") String paymentId, @RequestParam("approved") boolean approved,
                          RedirectAttributes redirect) {
        try {
            payments.resolveManually(paymentId, approved);
            redirect.addFlashAttribute("message", "Pagamento resolvido.");
        } catch (TicketingException ex) {
            redirect.addFlashAttribute("message", ErrorMessages.translate(ex.code()));
        }
        return "redirect:/admin";
    }

    @PostMapping("/check-in")
    public String checkIn(@RequestParam("code") String code, RedirectAttributes redirect) {
        redirect.addFlashAttribute("message", admin.checkIn(code));
        return "redirect:/admin";
    }
}
