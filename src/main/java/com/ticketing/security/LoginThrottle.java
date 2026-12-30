package com.ticketing.security;

import com.ticketing.config.LimitProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limita tentativas de login por IP e por conta. A tentativa é contada de forma atômica ANTES de autenticar
 * (requisições paralelas não furam o limite) e devolvida se o login der certo.
 */
@Component
public class LoginThrottle extends OncePerRequestFilter {

    private static final long WINDOW_SECONDS = 900;
    private static final Duration KNOWN_FOR = Duration.ofDays(30);

    private final RateLimiter limiter;
    private final int maxPerIp;
    private final int maxPerAccount;

    public LoginThrottle(RateLimiter limiter, LimitProperties limits) {
        this.limiter = limiter;
        this.maxPerIp = limits.loginFailuresPer15Minutes();
        this.maxPerAccount = limits.loginFailuresPerAccountPer15Minutes();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean form = "POST".equals(request.getMethod()) && "/login".equals(request.getServletPath());
        String header = request.getHeader("Authorization");
        boolean basic = header != null && header.regionMatches(true, 0, "Basic ", 0, 6)
                && request.getServletPath().startsWith("/api/");
        if (form || basic) {
            String email = form ? request.getParameter("email") : basicUser(header);
            String ipKey = "login:" + request.getRemoteAddr();
            if (!limiter.tryAcquire(ipKey, maxPerIp, WINDOW_SECONDS)) {
                limiter.refund(ipKey);
                response.sendError(429, "Too many login attempts");
                return;
            }
            // IP que já entrou nesta conta não é barrado por erros de terceiros; o limite por IP continua valendo.
            if (email != null && !limiter.isKnown(knownKey(email, request.getRemoteAddr()))
                    && !limiter.tryAcquire(accountKey(email), maxPerAccount, WINDOW_SECONDS)) {
                limiter.refund(accountKey(email));
                response.sendError(429, "Too many login attempts");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    @EventListener
    public void onSuccess(AuthenticationSuccessEvent event) {
        if (event.getAuthentication().getDetails() instanceof WebAuthenticationDetails details) {
            limiter.refund("login:" + details.getRemoteAddress());
            String email = event.getAuthentication().getName();
            String known = knownKey(email, details.getRemoteAddress());
            // Para IP já conhecido nada foi contado na conta, então não há o que devolver.
            if (!limiter.isKnown(known)) {
                limiter.refund(accountKey(email));
            }
            limiter.remember(known, KNOWN_FOR);
        }
    }

    private static String accountKey(String email) {
        return "login-account:" + email.trim().toLowerCase(Locale.ROOT);
    }

    private static String knownKey(String email, String ip) {
        return "login-known:" + email.trim().toLowerCase(Locale.ROOT) + ":" + ip;
    }

    private static String basicUser(String header) {
        try {
            String decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
            int colon = decoded.indexOf(':');
            return colon < 0 ? null : decoded.substring(0, colon);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
