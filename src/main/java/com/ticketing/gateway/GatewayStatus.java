package com.ticketing.gateway;

/** Situação de uma cobrança consultada no gateway. */
public enum GatewayStatus {
    APPROVED,
    DECLINED,
    /** A operadora ainda não decidiu (ex.: Pix aguardando pagamento). O pagamento continua PENDING. */
    PENDING,
    /** Só use quando houver certeza de que nada foi nem será cobrado. */
    NOT_FOUND
}
