package com.ticketing.integration;

import com.ticketing.gateway.GatewayStatus;
import com.ticketing.gateway.PaymentDeclinedException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.ticketing.gateway.GatewayCharge;
import com.ticketing.gateway.PaymentGateway;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Gateway de teste: conta as tentativas de cobrança, simula latência e pode ser forçado a recusar.
 * É o que permite provar "cobrou uma única vez" — o gateway simulado de produção não guarda nada.
 */
public class CountingPaymentGateway implements PaymentGateway {

    private final AtomicInteger attempts = new AtomicInteger();
    private final AtomicInteger pendingFailures = new AtomicInteger();
    private final Set<String> approved = ConcurrentHashMap.newKeySet();
    private volatile long delayMs = 100;
    private volatile GatewayStatus forcedStatus;

    @Override
    public void charge(GatewayCharge charge) {
        attempts.incrementAndGet();
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Gateway interrupted", e);
        }
        if (pendingFailures.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new PaymentDeclinedException("Card declined");
        }
        approved.add(charge.paymentId());
    }

    @Override
    public void refund(String paymentId, java.math.BigDecimal amount) {
        approved.remove(paymentId);
    }

    @Override
    public GatewayStatus findStatus(String paymentId) {
        if (forcedStatus != null) {
            return forcedStatus;
        }
        return approved.contains(paymentId) ? GatewayStatus.APPROVED : GatewayStatus.NOT_FOUND;
    }

    /** Quantas vezes o gateway foi chamado (a contagem sobe na entrada, antes da latência). */
    public int attempts() {
        return attempts.get();
    }

    public void setDelayMs(long delayMs) {
        this.delayMs = delayMs;
    }

    /** As próximas {@code count} cobranças serão recusadas. */
    public void failNext(int count) {
        pendingFailures.set(count);
    }

    public void reset() {
        attempts.set(0);
        approved.clear();
        pendingFailures.set(0);
        delayMs = 100;
        forcedStatus = null;
    }

    /** Força a resposta de {@code findStatus}; {@code null} volta ao normal. */
    public void forceStatus(GatewayStatus status) {
        forcedStatus = status;
    }
}
