package com.ticketing.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TicketCodeServiceTest {

    private final TicketCodeService codes = new TicketCodeService("segredo-de-teste");

    @Test
    void acceptsOnlyAuthenticCodes() {
        String code = codes.code(42);

        assertThat(codes.verify(code)).hasValue(42);
        assertThat(codes.verify(code.replaceFirst("42", "43"))).isEmpty();
        assertThat(codes.verify("lixo")).isEmpty();
        assertThat(new TicketCodeService("outro").verify(code)).isEmpty();
    }
}
