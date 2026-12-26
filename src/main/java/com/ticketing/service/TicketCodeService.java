package com.ticketing.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Código do ingresso, "idDaReserva.assinaturaHMAC", e o QR Code correspondente. */
@Service
public class TicketCodeService {

    private final SecretKeySpec key;

    public TicketCodeService(@Value("${ticketing.ticket-secret:}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            LoggerFactory.getLogger(TicketCodeService.class)
                    .warn("TICKET_SECRET not set: ticket codes will stop working after a restart");
        }
        this.key = new SecretKeySpec(bytes, "HmacSHA256");
    }

    public String code(long reservationId) {
        return reservationId + "." + signature(reservationId);
    }

    /** Devolve o id da reserva se a assinatura for autêntica. */
    public OptionalLong verify(String code) {
        String[] parts = code == null ? new String[0] : code.trim().split("\\.");
        if (parts.length != 2 || !parts[0].matches("\\d{1,18}")) {
            return OptionalLong.empty();
        }
        long id = Long.parseLong(parts[0]);
        boolean authentic = MessageDigest.isEqual(signature(id).getBytes(StandardCharsets.UTF_8),
                parts[1].getBytes(StandardCharsets.UTF_8));
        return authentic ? OptionalLong.of(id) : OptionalLong.empty();
    }

    /** SVG gerado só a partir da matriz do QR, sem texto do usuário. */
    public String qrSvg(long reservationId) {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(code(reservationId), BarcodeFormat.QR_CODE, 0, 0);
            StringBuilder path = new StringBuilder();
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    if (matrix.get(x, y)) {
                        path.append('M').append(x).append(' ').append(y).append("h1v1h-1z");
                    }
                }
            }
            return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"220\" height=\"220\" viewBox=\"0 0 "
                    + matrix.getWidth() + " " + matrix.getHeight() + "\" role=\"img\" aria-label=\"QR Code do ingresso\">"
                    + "<rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path fill=\"#000\" d=\"" + path + "\"/></svg>";
        } catch (WriterException error) {
            throw new IllegalStateException("Could not generate QR code", error);
        }
    }

    private String signature(long reservationId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] digest = mac.doFinal(("ticket:" + reservationId).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException(error);
        }
    }
}
