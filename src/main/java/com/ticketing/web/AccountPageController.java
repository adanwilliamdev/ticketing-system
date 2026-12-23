package com.ticketing.web;

import com.ticketing.dto.RegisterRequest;
import com.ticketing.exception.TicketingException;
import com.ticketing.security.RegistrationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AccountPageController {

    private final RegistrationService registrations;
    private final Validator validator;

    public AccountPageController(RegistrationService registrations, Validator validator) {
        this.registrations = registrations;
        this.validator = validator;
    }

    @GetMapping("/login")
    public String login() {
        return "account/login";
    }

    @GetMapping("/register")
    public String register() {
        return "account/register";
    }

    @PostMapping("/register")
    public String register(@RequestParam("email") String email, @RequestParam("password") String password,
                           HttpServletRequest request, RedirectAttributes redirect) {
        redirect.addFlashAttribute("email", email);
        if (!validator.validate(new RegisterRequest(email, password)).isEmpty()) {
            redirect.addFlashAttribute("registerError", "Informe um e-mail válido e uma senha de 8 a 72 caracteres.");
            return "redirect:/register";
        }
        try {
            registrations.register(email, password, request.getRemoteAddr());
        } catch (TicketingException ex) {
            redirect.addFlashAttribute("registerError", ErrorMessages.translate(ex.getMessage()));
            return "redirect:/register";
        }
        redirect.addFlashAttribute("registered", true);
        return "redirect:/login";
    }

    /** Rota protegida: leva ao login e depois volta ao evento. */
    @GetMapping("/events/{id:\\d+}/entrar")
    public String signInFor(@PathVariable("id") long id) {
        return "redirect:/events/" + id;
    }
}
