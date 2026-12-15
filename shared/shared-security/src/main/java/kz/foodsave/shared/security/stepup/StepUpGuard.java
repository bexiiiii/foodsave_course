package kz.foodsave.shared.security.stepup;

import kz.foodsave.shared.security.Secrets;
import jakarta.servlet.http.HttpServletRequest;
import kz.foodsave.shared.security.SecurityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Self-contained validator HMAC-signed elevated token. Не требует Redis —
 * любой сервис может проверить токен из header {@code X-Step-Up}.
 *
 * Должен быть тот же секрет {@code foodsave.stepup.secret} что в auth-service.
 *
 * Использование (вручную в контроллере):
 *   if (!stepUpGuard.isElevated("PAYOUT_APPROVE_LARGE")) {
 *       throw new FoodSaveException("STEP_UP_REQUIRED", "Step-up auth required");
 *   }
 */
@Component
public class StepUpGuard {

    private static final Logger log = LoggerFactory.getLogger(StepUpGuard.class);
    public static final String HEADER = "X-Step-Up";

    private final String secret;

    public StepUpGuard(@Value("${foodsave.stepup.secret:${STEP_UP_SECRET:CHANGE-ME-PRODUCTION}}") String secret,
                       @Value("${spring.profiles.active:}") String activeProfiles) {
        this.secret = Secrets.require(secret, "STEP_UP_SECRET", activeProfiles);
    }

    /** Проверяет наличие валидного elevated token в текущем HTTP request. */
    public boolean isElevated(String requiredPurpose) {
        String token = currentHeader();
        if (token == null || token.isBlank()) return false;
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        if (userId == null) return false;
        return validate(token, userId, requiredPurpose);
    }

    /** Прямая валидация для not-web контекстов (gRPC, scheduled). */
    public boolean validate(String elevatedToken, UUID userId, String requiredPurpose) {
        if (elevatedToken == null || elevatedToken.isBlank()) return false;
        try {
            byte[] raw = Base64.getUrlDecoder().decode(elevatedToken);
            String[] parts = new String(raw, StandardCharsets.UTF_8).split(":");
            if (parts.length != 4) return false;
            if (!parts[0].equals(userId.toString())) return false;
            if (!parts[1].equals(requiredPurpose)) return false;
            long expiresAt = Long.parseLong(parts[2]);
            if (Instant.ofEpochSecond(expiresAt).isBefore(Instant.now())) return false;

            String expectedHmac = hmac(parts[0] + "|" + parts[1] + "|" + parts[2]);
            return MessageDigest.isEqual(
                    expectedHmac.getBytes(StandardCharsets.UTF_8),
                    parts[3].getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.debug("step-up token validation failed: {}", e.getMessage());
            return false;
        }
    }

    private String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String currentHeader() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra) {
            HttpServletRequest req = sra.getRequest();
            return req == null ? null : req.getHeader(HEADER);
        }
        return null;
    }
}
