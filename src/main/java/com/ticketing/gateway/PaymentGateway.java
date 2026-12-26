package com.ticketing.gateway;

/**
 * Fronteira com o gateway de pagamento.
 * Ao integrar um gateway real, nunca registre em log nem persista dados de cartão, configure o timeout
 * do cliente HTTP e use {@code paymentId} como chave de idempotência.
 */
public interface PaymentGateway {

    /**
     * Retorno normal significa cobrança aprovada. {@link PaymentDeclinedException} significa recusa definitiva.
     * Qualquer outra exceção significa resultado desconhecido, que será reconciliado depois.
     */
    void charge(GatewayCharge charge);

    /** Consulta usada na reconciliação de pagamentos pendentes. */
    GatewayStatus findStatus(String paymentId);

    /** Estorno total. Deve ser idempotente por {@code paymentId}; lança exceção se não for confirmado. */
    void refund(String paymentId, java.math.BigDecimal amount);
}
