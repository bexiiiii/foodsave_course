package kz.foodsave.authservice.application;

import kz.foodsave.authservice.config.AuthProperties;
import kz.foodsave.authservice.infrastructure.ResendEmailSender;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * OTP issuance + verification backed by Redis.
 *
 * <p><b>Канал доставки:</b> Email через Resend. SMS OTP временно отключён
 * (см. закомментированный {@code smsSender.send(...)} ниже — вернём, когда
 * подключим SMS-провайдера). Телефон по-прежнему сохраняется в аккаунте
 * как идентификатор; OTP-код идёт на email.</p>
 *
 * Redis keys (ключ — phone, т.к. phone = account identifier):
 *   foodsave:otp:code:{phone}      → code              (TTL = props.otp.ttl)
 *   foodsave:otp:attempts:{phone}  → request counter   (TTL = props.otp.rateLimitWindow)
 */
@Service
public class OtpService {

    private static final Logger log = LoggerFactory.getLogger(OtpService.class);
    private static final SecureRandom RNG = new SecureRandom();

    private final StringRedisTemplate redis;
    private final SmsSender smsSender;                 // оставлен для быстрого возврата SMS
    private final ResendEmailSender emailSender;
    private final AuthProperties props;

    public OtpService(StringRedisTemplate redis,
                      SmsSender smsSender,
                      ResendEmailSender emailSender,
                      AuthProperties props) {
        this.redis = redis;
        this.smsSender = smsSender;
        this.emailSender = emailSender;
        this.props = props;
    }

    /** Неверных вводов на один код; после этого код сгорает и нужен новый. */
    static final int MAX_WRONG_CODES = 5;

    public void sendOtp(String phone, String email, String locale) {
        String attemptsKey = "foodsave:otp:attempts:" + phone;
        Long attempts = redis.opsForValue().increment(attemptsKey);
        if (attempts != null && attempts == 1L) {
            redis.expire(attemptsKey, props.otp().rateLimitWindow());
        }
        if (attempts != null && attempts > props.otp().maxAttemptsPerWindow()) {
            throw new ConflictException("OTP rate limit exceeded. Try again in %d seconds"
                    .formatted(props.otp().rateLimitWindow().toSeconds()));
        }

        String code = generateCode(props.otp().length());
        String codeKey = "foodsave:otp:code:" + phone;
        // Bind the code to the email address that received it. Without this a valid
        // code for a phone number could be submitted together with another email.
        redis.opsForValue().set(codeKey, code + "|" + normalizeEmail(email), props.otp().ttl());
        redis.delete("foodsave:otp:fails:" + phone);

        // ── SMS OTP временно отключён ───────────────────────────────
        // smsSender.send(phone, "FoodSave: код подтверждения " + code);
        // ── Email OTP через Resend ───────────────────────────────────
        emailSender.sendOtp(email, code, locale);

        log.info("OTP issued for phone={} email-delivery (attempt {})", maskPhone(phone), attempts);
    }

    public boolean verifyOtp(String phone, String email, String code) {
        String codeKey = "foodsave:otp:code:" + phone;
        String failsKey = "foodsave:otp:fails:" + phone;
        String stored = redis.opsForValue().get(codeKey);
        if (stored == null) {
            throw new FoodSaveException("OTP_EXPIRED", "OTP code expired or not requested");
        }
        // Без счётчика 6-значный код перебирался запросами без ограничений. Попытку
        // считаем ДО сравнения (атомарный INCR): иначе параллельные запросы успевали
        // проверить код раньше, чем счётчик вырастет.
        Long tries = redis.opsForValue().increment(failsKey);
        if (tries != null && tries == 1L) redis.expire(failsKey, props.otp().ttl());
        if (tries != null && tries > MAX_WRONG_CODES) {
            redis.delete(codeKey);
            throw new FoodSaveException("OTP_EXPIRED", "Too many wrong codes. Request a new one");
        }
        String[] parts = stored.split("\\|", 2);
        if (parts.length != 2 || !parts[0].equals(code) || !parts[1].equals(normalizeEmail(email))) {
            if (tries != null && tries == MAX_WRONG_CODES) redis.delete(codeKey);
            return false;
        }
        redis.delete(codeKey);
        redis.delete(failsKey);
        redis.delete("foodsave:otp:attempts:" + phone);
        return true;
    }

    private static String generateCode(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(RNG.nextInt(10));
        return sb.toString();
    }

    private static String maskPhone(String phone) {
        if (phone.length() < 7) return "****";
        return phone.substring(0, 4) + "***" + phone.substring(phone.length() - 2);
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
