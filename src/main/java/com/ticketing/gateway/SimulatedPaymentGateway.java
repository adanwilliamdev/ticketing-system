package com.ticketing.gateway;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.ticketing.config.TicketingProperties;
import org.springframework.stereotype.Component;

/** Gateway simulado: só espera (padrão 2s) e aprova. */
@Component
public class SimulatedPaymentGateway implements PaymentGateway {

    private final long delayMs;
    // Memória apenas do simulador: após um reinício, cobranças anteriores aparecem como NOT_FOUND.
    private final Set<String> approved = ConcurrentHashMap.newKeySet();

    public SimulatedPaymentGateway(TicketingProperties properties) {
        this.delayMs = properties.paymentGatewayDelayMs();
    }

    @Override
    public void charge(GatewayCharge charge) {
        if (delayMs <= 0) {
            approved.add(charge.paymentId());
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Payment gateway call interrupted", e);
        }
        approved.add(charge.paymentId());
    }

    @Override
    public GatewayStatus findStatus(String paymentId) {
        return approved.contains(paymentId) ? GatewayStatus.APPROVED : GatewayStatus.NOT_FOUND;
    }
}
