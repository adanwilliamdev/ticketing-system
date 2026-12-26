package com.ticketing.gateway;

import org.springframework.beans.factory.annotation.Value;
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

    /** Comportamento das cobranças, para demonstrar os fluxos de erro. */
    public enum Mode {
        APPROVE, DECLINE, TIMEOUT
    }

    private final Mode mode;

    public SimulatedPaymentGateway(TicketingProperties properties,
                                   @Value("${ticketing.payment-simulator-mode:APPROVE}") Mode mode) {
        this.mode = mode;
        // TIMEOUT responde depois do limite de espera: o pagamento fica PENDING até a reconciliação.
        this.delayMs = mode == Mode.TIMEOUT
                ? properties.paymentGatewayTimeoutMs() + 2_000
                : properties.paymentGatewayDelayMs();
    }

    @Override
    public void charge(GatewayCharge charge) {
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Payment gateway call interrupted", e);
            }
        }
        if (mode == Mode.DECLINE) {
            throw new PaymentDeclinedException("Card declined (simulated)");
        }
        approved.add(charge.paymentId());
    }

    @Override
    public void refund(String paymentId, java.math.BigDecimal amount) {
        approved.remove(paymentId);
    }

    @Override
    public GatewayStatus findStatus(String paymentId) {
        return approved.contains(paymentId) ? GatewayStatus.APPROVED : GatewayStatus.NOT_FOUND;
    }
}
