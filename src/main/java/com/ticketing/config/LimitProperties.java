package com.ticketing.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Limites antiabuso (prefixo {@code ticketing.limits}). */
@ConfigurationProperties(prefix = "ticketing.limits")
public record LimitProperties(
        @DefaultValue("4") int activePerUser,
        @DefaultValue("8") int activePerIp,
        @DefaultValue("30") int reservationAttemptsPerMinute,
        @DefaultValue("5") int registrationsPerHour,
        @DefaultValue("10") int loginFailuresPer15Minutes,
        @DefaultValue("30") int loginFailuresPerAccountPer15Minutes) {
}
