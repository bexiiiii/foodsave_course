package kz.foodsave.authservice.stepup;

import kz.foodsave.shared.security.Secrets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Step-up auth: для critical actions (payout > 500k, изменение commission, revoke admin sessions).
 *
 * <p>Flow:
 * <ol>
 *   <li>Клиент: POST /auth/step-up/challenge — отправляет SMS OTP / requires biometric</li>
 *   <li>Клиент: POST /auth/step-up/verify {challengeId, code} — возвращает elevated token</li>
 *   <li>Клиент при критичном действии передаёт header {@code X-Step-Up: <elevated_token>}</li>
 *   <li>Backend (StepUpGuard) валидирует HMAC + не-истёк + правильный purpose</li>
 * </ol>
 *
 * <p>Elevated token формат: base64url({userId}:{purpose}:{expiresAt}:{hmac}).
 * HMAC = HMAC-SHA256(secret, "userId|purpose|expiresAt"). TTL = 5 минут.
 * Сами challenge'и хранятся в Redis с TTL 10 минут.
 */
@Service
public class StepUpService {

    private static final Logger log = LoggerFactory.getLogger(StepUpService.class);
    private static final Duration CHALLENGE_TTL = Duration.ofMinutes(10);
    private static final Duration ELEVATED_TTL = Duration.ofMinutes(5);
    private static final String CHALLENGE_KEY = "stepup:challenge:";
    private static final SecureRandom RND = new SecureRandom();

    private final StringRedisTemplate redis;
    private final String secret;

    public StepUpService(StringRedisTemplate redis,
                         @Value("${foodsave.stepup.secret:${STEP_UP_SECRET:CHANGE-ME-PRODUCTION}}") String secret,
                         @Value("${spring.profiles.active:}") String activeProfiles) {
        this.redis = redis;
        this.secret = Secrets.require(secret, "STEP_UP_SECRET", activeProfiles);
    }

    public record Challenge(String challengeId, String otp) {}

    /** Создать challenge: генерим OTP, кладём в Redis. В prod — отправить SMS через notification-service. */
    public Challenge createChallenge(UUID userId, String purpose) {
        String challengeId = UUID.randomUUID().toString();
        String otp = String.format("%06d", RND.nextInt(1_000_000));
        String value = userId + "|" + purpose + "|" + otp;
        redis.opsForValue().set(CHALLENGE_KEY + challengeId, value, CHALLENGE_TTL);
        log.info("step-up challenge issued for user={} purpose={}", userId, purpose);
        return new Challenge(challengeId, otp);
    }

    /** Verify: проверка OTP + выдача elevated token. */
    public Optional<String> verifyAndIssue(UUID userId, String purpose, String challengeId, String otp) {
        String value = redis.opsForValue().get(CHALLENGE_KEY + challengeId);
        if (value == null) return Optional.empty();
        String[] parts = value.split("\\|");
        if (parts.length != 3
                || !parts[0].equals(userId.toString())
                || !parts[1].equals(purpose)
                || !parts[2].equals(otp)) {
            return Optional.empty();
        }
        // one-shot: удаляем challenge сразу
        redis.delete(CHALLENGE_KEY + challengeId);
        return Optional.of(issueElevatedToken(userId, purpose));
    }

    /** Валидация elevated token при critical action. */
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
            return constantTimeEquals(expectedHmac, parts[3]);
        } catch (Exception e) {
            log.debug("step-up token validation failed: {}", e.getMessage());
            return false;
        }
    }

    private String issueElevatedToken(UUID userId, String purpose) {
        long expiresAt = Instant.now().plus(ELEVATED_TTL).getEpochSecond();
        String payload = userId + "|" + purpose + "|" + expiresAt;
        String hmac = hmac(payload);
        String raw = userId + ":" + purpose + ":" + expiresAt + ":" + hmac;
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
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

    /** Constant-time string comparison (предотвращает timing attacks). */
    private static boolean constantTimeEquals(String a, String b) {
        try {
            return MessageDigest.isEqual(
                    a.getBytes(StandardCharsets.UTF_8),
                    b.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }
}
