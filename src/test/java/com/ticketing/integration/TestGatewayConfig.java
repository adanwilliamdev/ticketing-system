package com.ticketing.integration;

import com.ticketing.gateway.PaymentGateway;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Troca o gateway simulado pelo {@link CountingPaymentGateway} nos testes de integração. */
@TestConfiguration(proxyBeanMethods = false)
public class TestGatewayConfig {

    @Bean
    @Primary
    CountingPaymentGateway countingPaymentGateway() {
        return new CountingPaymentGateway();
    }
}
