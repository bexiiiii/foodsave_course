package kz.foodsave.orderservice.application;

import kz.foodsave.shared.security.Secrets;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import kz.foodsave.orderservice.domain.Order;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * QR-токен самовывоза — короткоживущий подписанный токен (НЕ статический id).
 *
 * <pre>
 * token   = BASE64URL(payload) + "." + BASE64URL(HMAC_SHA256(secret, BASE64URL(payload)))
 * payload = { "oid": orderId, "pid": partnerId, "v": pickupTokenVersion, "exp": epochSeconds }
 * </pre>
 *
 * Проверка: подпись (constant-time) → exp → version == order.pickup_token_version
 * → pid == заведение сканирующего сотрудника (проверяется в OrderService).
 */
@Service
public class PickupTokenService {

    private final ObjectMapper mapper = new ObjectMapper();
    private final byte[] secret;
    private final Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
    private final Base64.Decoder b64d = Base64.getUrlDecoder();

    public PickupTokenService(
            @Value("${foodsave.order.pickup-token-secret:${PICKUP_TOKEN_SECRET:dev-pickup-secret-change-in-prod}}") String secret,
            @Value("${spring.profiles.active:}") String activeProfiles) {
        this.secret = Secrets.require(secret, "PICKUP_TOKEN_SECRET", activeProfiles).getBytes(StandardCharsets.UTF_8);
    }

    /** Подписать токен под текущую версию заказа и срок действия pickup-окна. */
    public Issued issue(Order o) {
        Instant exp = o.getOrderCodeExpiresAt() != null
                ? o.getOrderCodeExpiresAt()
                : o.getPickupWindowEnd();
        ObjectNode payload = mapper.createObjectNode();
        payload.put("oid", o.getId().toString());
        payload.put("pid", o.getPartnerId().toString());
        payload.put("v", o.getPickupTokenVersion());
        payload.put("exp", exp.getEpochSecond());
        String body;
        try {
            body = b64.encodeToString(mapper.writeValueAsBytes(payload));
        } catch (Exception e) {
            throw new FoodSaveException("PICKUP_TOKEN_SIGN_FAILED", "Cannot serialize pickup token");
        }
        String token = body + "." + b64.encodeToString(hmac(body));
        return new Issued(token, exp);
    }

    /** Проверить подпись + срок. Бросает FoodSaveException при невалидности. */
    public Parsed verify(String token) {
        if (token == null || !token.contains(".")) {
            throw new FoodSaveException("PICKUP_TOKEN_INVALID", "Malformed pickup token");
        }
        int dot = token.indexOf('.');
        String body = token.substring(0, dot);
        String sig = token.substring(dot + 1);
        byte[] expected = hmac(body);
        byte[] actual;
        try {
            actual = b64d.decode(sig);
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("PICKUP_TOKEN_INVALID", "Bad signature encoding");
        }
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new FoodSaveException("PICKUP_TOKEN_INVALID", "Signature mismatch");
        }
        JsonNode p;
        try {
            p = mapper.readTree(b64d.decode(body));
        } catch (Exception e) {
            throw new FoodSaveException("PICKUP_TOKEN_INVALID", "Bad payload");
        }
        long exp = p.path("exp").asLong(0);
        if (exp <= 0 || Instant.now().getEpochSecond() > exp) {
            throw new FoodSaveException("PICKUP_TOKEN_EXPIRED", "Pickup token expired");
        }
        try {
            return new Parsed(
                    UUID.fromString(p.path("oid").asText()),
                    UUID.fromString(p.path("pid").asText()),
                    p.path("v").asInt(-1),
                    Instant.ofEpochSecond(exp));
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("PICKUP_TOKEN_INVALID", "Bad ids in token");
        }
    }

    private byte[] hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new FoodSaveException("PICKUP_TOKEN_SIGN_FAILED", "HMAC failure");
        }
    }

    public record Issued(String token, Instant expiresAt) {}
    public record Parsed(UUID orderId, UUID partnerId, int version, Instant expiresAt) {}
}
