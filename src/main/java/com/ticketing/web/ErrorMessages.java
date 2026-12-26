package com.ticketing.web;

import com.ticketing.exception.ErrorCode;

/** Textos das páginas para cada erro de domínio. O switch exaustivo não compila se faltar um código. */
public final class ErrorMessages {

    private ErrorMessages() {
    }

    public static String translate(ErrorCode code) {
        return switch (code) {
            case EVENT_NOT_FOUND -> "Evento não encontrado.";
            case SEAT_NOT_FOUND -> "Assento não encontrado.";
            case RESERVATION_NOT_FOUND -> "Reserva não encontrada.";
            case PAYMENT_NOT_FOUND -> "Pagamento não encontrado.";
            case SOLD_OUT -> "Não há mais ingressos disponíveis para este evento.";
            case SEAT_UNAVAILABLE -> "Este assento não está mais disponível.";
            case SEAT_ALREADY_RESERVED -> "Este assento já tem uma reserva ativa.";
            case SEAT_LOCK_BUSY -> "Muita gente tentando reservar esse assento agora. Tente de novo.";
            case RESERVATION_NOT_ACTIVE -> "Esta reserva não está mais ativa.";
            case RESERVATION_EXPIRED -> "Esta reserva expirou.";
            case RESERVATION_INVALID -> "Reserva inválida ou expirada.";
            case RESERVATION_LOCK_BUSY -> "Não foi possível processar agora. Tente novamente em instantes.";
            case PAYMENT_LOCK_BUSY -> "Não foi possível processar o pagamento agora. Tente novamente.";
            case RESERVATION_LIMIT_REACHED -> "Você atingiu o limite de reservas ativas. Conclua ou cancele uma antes de reservar outra.";
            case TOO_MANY_RESERVATION_ATTEMPTS -> "Muitas tentativas. Aguarde um minuto.";
            case TOO_MANY_REGISTRATIONS -> "Muitos cadastros a partir desta rede. Tente mais tarde.";
            case EMAIL_ALREADY_REGISTERED -> "Este e-mail já está cadastrado.";
            case PASSWORD_TOO_LONG -> "A senha é longa demais.";
            case SALES_CLOSED -> "As vendas para este evento estão encerradas.";
            case PAYMENT_IN_PROGRESS -> "Já existe um pagamento em processamento.";
            case CANCEL_REFUSED -> "Não foi possível cancelar esta reserva.";
            case DUPLICATE_PAYMENT -> "Este pagamento já foi processado.";
            case PAYMENT_DECLINED -> "O pagamento foi recusado pela operadora. Tente novamente ou use outro método.";
        };
    }
}
