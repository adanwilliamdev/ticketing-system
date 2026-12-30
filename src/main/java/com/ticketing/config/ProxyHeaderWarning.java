package com.ticketing.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Avisa uma vez quando há um proxy na frente, mas os cabeçalhos dele estão sendo ignorados. */
@Component
public class ProxyHeaderWarning extends OncePerRequestFilter {

    private final boolean ignoringHeaders;
    private final AtomicBoolean warned = new AtomicBoolean();

    public ProxyHeaderWarning(@Value("${server.forward-headers-strategy:none}") String strategy) {
        this.ignoringHeaders = "none".equalsIgnoreCase(strategy);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (ignoringHeaders && request.getHeader("X-Forwarded-For") != null && warned.compareAndSet(false, true)) {
            LoggerFactory.getLogger(ProxyHeaderWarning.class).warn(
                    "X-Forwarded-For received but FORWARD_HEADERS_STRATEGY=none: clients behind a proxy "
                            + "share the same IP limits");
        }
        chain.doFilter(request, response);
    }
}
