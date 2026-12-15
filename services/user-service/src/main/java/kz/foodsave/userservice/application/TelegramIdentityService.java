package kz.foodsave.userservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

/** Verifies Telegram WebApp initData before a FoodSave profile is linked. */
@Service
public class TelegramIdentityService {

    private static final long MAX_AUTH_AGE_SECONDS = 15 * 60;

    private final ObjectMapper mapper;
    private final String botToken;

    public TelegramIdentityService(ObjectMapper mapper,
                                   @Value("${foodsave.telegram.bot-token:}") String botToken) {
        this.mapper = mapper;
        this.botToken = botToken == null ? "" : botToken.trim();
    }

    public String verifiedTelegramUserId(String initData) {
        if (botToken.isEmpty()) {
            throw new FoodSaveException("TELEGRAM_LINK_UNAVAILABLE",
                    "Telegram linking is not configured");
        }
        Map<String, String> values = parse(initData);
        String suppliedHash = values.remove("hash");
        String authDate = values.get("auth_date");
        String userJson = values.get("user");
        if (suppliedHash == null || authDate == null || userJson == null) {
            throw new FoodSaveException("TELEGRAM_INIT_DATA_INVALID", "Incomplete Telegram identity payload");
        }
        long issuedAt;
        try {
            issuedAt = Long.parseLong(authDate);
        } catch (NumberFormatException e) {
            throw new FoodSaveException("TELEGRAM_INIT_DATA_INVALID", "Invalid Telegram auth date");
        }
        if (issuedAt > Instant.now().getEpochSecond() + 60
                || Instant.now().getEpochSecond() - issuedAt > MAX_AUTH_AGE_SECONDS) {
            throw new FoodSaveException("TELEGRAM_INIT_DATA_EXPIRED", "Telegram identity payload expired");
        }
        String dataCheckString = values.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .reduce((left, right) -> left + "\n" + right)
                .orElse("");
        byte[] expected = hmac(hmac("WebAppData".getBytes(StandardCharsets.UTF_8),
                botToken.getBytes(StandardCharsets.UTF_8)), dataCheckString.getBytes(StandardCharsets.UTF_8));
        byte[] supplied;
        try {
            supplied = java.util.HexFormat.of().parseHex(suppliedHash);
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("TELEGRAM_INIT_DATA_INVALID", "Invalid Telegram signature");
        }
        if (!MessageDigest.isEqual(expected, supplied)) {
            throw new FoodSaveException("TELEGRAM_INIT_DATA_INVALID", "Telegram signature mismatch");
        }
        try {
            JsonNode user = mapper.readTree(userJson);
            String id = user.path("id").asText();
            if (id.isBlank()) throw new IllegalArgumentException("Missing Telegram user id");
            return id;
        } catch (Exception e) {
            throw new FoodSaveException("TELEGRAM_INIT_DATA_INVALID", "Invalid Telegram user payload");
        }
    }

    private static Map<String, String> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new FoodSaveException("TELEGRAM_INIT_DATA_INVALID", "Missing Telegram identity payload");
        }
        Map<String, String> values = new TreeMap<>();
        for (String part : raw.split("&")) {
            int separator = part.indexOf('=');
            if (separator <= 0) continue;
            String key = URLDecoder.decode(part.substring(0, separator), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(part.substring(separator + 1), StandardCharsets.UTF_8);
            values.put(key, value);
        }
        return values;
    }

    private static byte[] hmac(byte[] key, byte[] value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}
