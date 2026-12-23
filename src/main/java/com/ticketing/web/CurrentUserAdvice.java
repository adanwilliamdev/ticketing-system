package com.ticketing.web;

import com.ticketing.security.AccountPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Disponibiliza o usuário logado ({@code currentUser}) às páginas. */
@ControllerAdvice(basePackages = "com.ticketing.web")
public class CurrentUserAdvice {

    @ModelAttribute("currentUser")
    public String currentUser(@AuthenticationPrincipal AccountPrincipal principal) {
        return principal == null ? null : principal.email();
    }
}
