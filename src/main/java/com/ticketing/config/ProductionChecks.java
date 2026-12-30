package com.ticketing.config;

import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Com o profile "prod", recusa subir com segredo de ingressos ausente, curto ou público. */
@Component
@Profile("prod")
public class ProductionChecks {

    public ProductionChecks(@Value("${ticketing.ticket-secret:}") String secret) {
        if (secret.getBytes(StandardCharsets.UTF_8).length < 32
                || secret.equals("somente-para-desenvolvimento-local")) {
            throw new IllegalStateException(
                    "TICKET_SECRET must be a private random value of at least 32 bytes in production");
        }
    }
}
