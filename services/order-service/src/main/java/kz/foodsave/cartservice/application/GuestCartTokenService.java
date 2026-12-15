package kz.foodsave.cartservice.application;

import kz.foodsave.shared.security.Secrets;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
 * Guest-cart token — HMAC-SHA256 signed, claims {gid, exp}.
 * Format identical to PickupTokenService: BASE64URL(payload).BASE64URL(sig).
 */
@Service
public class GuestCartTokenService {

    private final ObjectMapper mapper = new ObjectMapper();
    private final byte[] secret;
    private final long ttlSeconds;
    private final Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
    private final Base64.Decoder b64d = Base64.getUrlDecoder();

    public GuestCartTokenService(
            @Value("${foodsave.cart.guest.secret:${GUEST_CART_SECRET:dev-guest-cart-secret-change-in-prod}}") String secret,
            @Value("${foodsave.cart.guest.ttl-seconds:86400}") long ttlSeconds,
            @Value("${spring.profiles.active:}") String activeProfiles) {
        this.secret = Secrets.require(secret, "GUEST_CART_SECRET", activeProfiles).getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
    }

    public Issued issue(UUID guestCartId) {
        Instant exp = Instant.now().plusSeconds(ttlSeconds);
        ObjectNode payload = mapper.createObjectNode();
        payload.put("gid", guestCartId.toString());
        payload.put("exp", exp.getEpochSecond());
        String body;
        try { body = b64.encodeToString(mapper.writeValueAsBytes(payload)); }
        catch (Exception e) { throw new FoodSaveException("GUEST_TOKEN_SIGN_FAILED", "Cannot serialize"); }
        String token = body + "." + b64.encodeToString(hmac(body));
        return new Issued(token, exp);
    }

    public UUID verifyAndExtractCartId(String token) {
        if (token == null || !token.contains(".")) {
            throw new FoodSaveException("GUEST_TOKEN_INVALID", "Malformed guest token");
        }
        int dot = token.indexOf('.');
        String body = token.substring(0, dot);
        String sig = token.substring(dot + 1);
        byte[] expected = hmac(body);
        byte[] actual;
        try { actual = b64d.decode(sig); }
        catch (IllegalArgumentException e) { throw new FoodSaveException("GUEST_TOKEN_INVALID", "Bad signature"); }
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new FoodSaveException("GUEST_TOKEN_INVALID", "Signature mismatch");
        }
        JsonNode p;
        try { p = mapper.readTree(b64d.decode(body)); }
        catch (Exception e) { throw new FoodSaveException("GUEST_TOKEN_INVALID", "Bad payload"); }
        long exp = p.path("exp").asLong(0);
        if (exp <= 0 || Instant.now().getEpochSecond() > exp) {
            throw new FoodSaveException("GUEST_TOKEN_EXPIRED", "Guest cart token expired");
        }
        try { return UUID.fromString(p.path("gid").asText()); }
        catch (IllegalArgumentException e) { throw new FoodSaveException("GUEST_TOKEN_INVALID", "Bad gid"); }
    }

    private byte[] hmac(String data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(secret, "HmacSHA256"));
            return m.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new FoodSaveException("GUEST_TOKEN_SIGN_FAILED", "HMAC failure");
        }
    }

    public record Issued(String token, Instant expiresAt) {}
}
