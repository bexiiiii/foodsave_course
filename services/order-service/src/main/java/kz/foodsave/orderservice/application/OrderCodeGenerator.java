package kz.foodsave.orderservice.application;

import kz.foodsave.shared.security.Secrets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Генерация и верификация кода заказа.
 * Алфавит: A-Z + 0-9 БЕЗ похожих символов 0/O, 1/I/L. Длина 6.
 */
@Component
public class OrderCodeGenerator {

    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 6;

    private final SecureRandom rnd = new SecureRandom();
    private final String secret;

    public OrderCodeGenerator(@Value("${foodsave.order.code-secret:dev-secret-change-me}") String secret,
                              @Value("${spring.profiles.active:}") String activeProfiles) {
        this.secret = Secrets.require(secret, "ORDER_CODE_SECRET", activeProfiles);
    }

    public String generate() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(ALPHABET.charAt(rnd.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    public String hash(UUID partnerId, String code) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String input = secret + ":" + partnerId + ":" + code;
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public String normalize(String code) {
        if (code == null) return null;
        return code.trim().toUpperCase();
    }
}
