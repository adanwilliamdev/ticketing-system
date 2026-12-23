package com.ticketing.security;

import com.ticketing.config.LimitProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bloqueia o IP com muitas falhas de login, no formulário ou no HTTP Basic. */
@Component
public class LoginThrottle extends OncePerRequestFilter {

    private static final long WINDOW_SECONDS = 900;

    private final RateLimiter limiter;
    private final int maxFailures;

    public LoginThrottle(RateLimiter limiter, LimitProperties limits) {
        this.limiter = limiter;
        this.maxFailures = limits.loginFailuresPer15Minutes();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean login = ("POST".equals(request.getMethod()) && "/login".equals(request.getServletPath()))
                || request.getHeader("Authorization") != null && request.getServletPath().startsWith("/api/");
        if (login && limiter.current("login:" + request.getRemoteAddr()) >= maxFailures) {
            response.sendError(429, "Too many login attempts");
            return;
        }
        chain.doFilter(request, response);
    }

    @EventListener
    public void onFailure(AbstractAuthenticationFailureEvent event) {
        if (event.getAuthentication().getDetails() instanceof WebAuthenticationDetails details) {
            limiter.increment("login:" + details.getRemoteAddress(), WINDOW_SECONDS);
        }
    }
}
