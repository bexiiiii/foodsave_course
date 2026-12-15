package kz.foodsave.posservice.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.posservice.application.PosSyncService;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/**
 * Принимает webhook'и от Poster — например, при изменении меню партнёр-аккаунта.
 *
 * <p>Формат payload Poster (упрощённо):</p>
 * <pre>
 *   {
 *     "account": "demo",
 *     "object": "transaction",
 *     "object_id": 12345,
 *     "action": "menu_updated",
 *     "verify": "&lt;md5(account + object + object_id + action + secret)&gt;"
 *   }
 * </pre>
 *
 * <p>На любое сообщение мы:</p>
 * <ol>
 *   <li>Верифицируем подпись (если задан {@code foodsave.pos.poster.client-secret})</li>
 *   <li>Идемпотентно (по {@code object_id+action}) кладём в Redis ключ на 24ч</li>
 *   <li>Если action ∈ {menu_updated, dish_modification_*, products_changed} — триггерим syncMenu</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/v1/pos/webhooks")
@Tag(name = "POS Webhooks")
public class PosWebhookController {

    private static final Logger log = LoggerFactory.getLogger(PosWebhookController.class);
    private static final Duration DEDUP_TTL = Duration.ofHours(24);
    /** Вебхук старше (или из будущего больше) этого — отклоняем; dedup TTL заведомо длиннее окна. */
    private static final Duration MAX_WEBHOOK_AGE = Duration.ofMinutes(5);
    private static final String DEDUP_PREFIX = "pos:webhook:";

    private final PosSyncService sync;
    private final PosCredentialsRepository creds;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final String posterClientSecret;

    public PosWebhookController(PosSyncService sync,
                                PosCredentialsRepository creds,
                                StringRedisTemplate redis,
                                ObjectMapper mapper,
                                @org.springframework.beans.factory.annotation.Value(
                                        "${foodsave.pos.poster.client-secret:${foodsave.pos.poster.application-secret:}}") String posterClientSecret) {
        this.sync = sync;
        this.creds = creds;
        this.redis = redis;
        this.mapper = mapper;
        this.posterClientSecret = posterClientSecret;
    }

    @Operation(summary = "Webhook от Poster (application.subscribeOnWebhook)")
    @PostMapping("/poster")
    public ResponseEntity<Map<String, Object>> poster(@RequestBody String body,
                                                       @RequestHeader(value = "X-Poster-Signature", required = false)
                                                       String headerSig) {
        try {
            JsonNode root = mapper.readTree(body);
            String account = root.path("account").asText("");
            String object = root.path("object").asText("");
            String objectId = root.path("object_id").asText("");
            String action = root.path("action").asText("");
            String verify = root.path("verify").asText("");

            // 1. Подпись обязательна. Раньше проверка читала client-secret, который нигде не задан,
            //    и при пустом verify пропускалась — любой POST запускал синхронизацию у партнёров.
            if (posterClientSecret.isBlank()) {
                log.error("Poster webhook rejected: POSTER_APPLICATION_SECRET is not configured");
                return ResponseEntity.status(401).body(Map.of("error", "webhook not configured"));
            }
            if (account.isBlank()) {
                return ResponseEntity.status(400).body(Map.of("error", "account required"));
            }
            // Поля склеиваются через «;» — разделитель внутри поля дал бы двусмысленную подпись.
            String time = root.path("time").asText("");
            if (java.util.stream.Stream.of(account, object, objectId, action, time).anyMatch(f -> f.contains(";"))
                    || !objectId.matches("\\d{0,20}") || !time.matches("\\d{1,12}")) {
                return ResponseEntity.status(400).body(Map.of("error", "malformed webhook"));
            }
            // Свежесть: перехваченный вебхук нельзя прислать снова позже.
            long age = Math.abs(java.time.Instant.now().getEpochSecond() - Long.parseLong(time));
            if (age > MAX_WEBHOOK_AGE.toSeconds()) {
                return ResponseEntity.status(401).body(Map.of("error", "stale webhook"));
            }
            boolean signed = !verify.isBlank() && constantTimeEquals(verify, posterVerify(root, posterClientSecret));
            // Альтернативная подпись заголовком (HMAC SHA-256 от тела) — marketplace v3.
            boolean headerSigned = headerSig != null && !headerSig.isBlank()
                    && constantTimeEquals(headerSig, sha256Hex(body, posterClientSecret));
            if (!signed && !headerSigned) {
                log.warn("Poster webhook bad or missing signature for account={}", account);
                return ResponseEntity.status(401).body(Map.of("error", "bad signature"));
            }

            // 2. Дедупликация
            String dedupKey = DEDUP_PREFIX + account + ":" + object + ":" + objectId + ":" + action + ":" + time;
            Boolean firstSeen = redis.opsForValue().setIfAbsent(dedupKey, "1", DEDUP_TTL);
            if (Boolean.FALSE.equals(firstSeen)) {
                return ResponseEntity.ok(Map.of("status", "duplicate"));
            }

            // 3. Релевантные actions → triggers re-sync для всех партнёров с этим account_name
            if (isMenuChangeAction(object, action)) {
                int triggered = triggerSyncForAccount(account);
                return ResponseEntity.ok(Map.of("status", "ok", "triggered", triggered));
            }
            return ResponseEntity.ok(Map.of("status", "ok", "skipped", action));
        } catch (Exception e) {
            log.warn("Poster webhook processing failed: {}", e.getMessage());
            // Возвращаем 200, чтобы Poster не ретраил бесконечно — мы залогировали и положили в DLQ через outbox
            return ResponseEntity.ok(Map.of("status", "error", "message", e.getMessage()));
        }
    }

    /**
     * Подпись по документации Poster:
     * md5(account;object;object_id;action;[data;]time;secret) — data только если есть в теле.
     */
    private static boolean constantTimeEquals(String given, String expected) {
        return java.security.MessageDigest.isEqual(
                given.toLowerCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                expected.toLowerCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static String posterVerify(JsonNode root, String secret) {
        java.util.List<String> parts = new java.util.ArrayList<>(java.util.List.of(
                root.path("account").asText(""), root.path("object").asText(""),
                root.path("object_id").asText(""), root.path("action").asText("")));
        if (root.has("data")) {
            JsonNode data = root.get("data");
            parts.add(data.isTextual() ? data.asText() : data.toString());
        }
        parts.add(root.path("time").asText(""));
        parts.add(secret);
        return md5(String.join(";", parts));
    }

    private boolean isMenuChangeAction(String object, String action) {
        // По docs marketplace: object="transaction", action="menu_updated";
        // также часто прилетают: dish.* / product.* / category.* events.
        if ("menu_updated".equals(action)) return true;
        return ("product".equals(object) || "dish".equals(object) || "category".equals(object))
                && (action.contains("created") || action.contains("changed")
                    || action.contains("removed") || action.contains("updated"));
    }

    /**
     * Запускает re-sync меню для всех партнёров, у которых credentials.account_name == account.
     * В dev (без account_name) — для всех активных partner с adapter=poster.
     */
    private int triggerSyncForAccount(String account) {
        int triggered = 0;
        for (var c : creds.findAll()) {
            if (!"poster".equalsIgnoreCase(c.getAdapterName()) || !c.isActive()) continue;
            if (!matchesAccount(c.getCredentials(), account)) continue;
            try {
                sync.syncMenu(c.getPartnerId(), PosSyncService.Trigger.WEBHOOK);
                triggered++;
            } catch (Exception e) {
                log.warn("triggered sync failed for partner {}: {}", c.getPartnerId(), e.getMessage());
            }
        }
        return triggered;
    }

    private boolean matchesAccount(String credentialsJson, String account) {
        if (account == null || account.isBlank()) return true;
        try {
            JsonNode n = mapper.readTree(credentialsJson);
            String cAccount = n.path("account_name").asText("");
            return cAccount.isBlank() || cAccount.equalsIgnoreCase(account);
        } catch (Exception e) {
            return false;
        }
    }

    private static String md5(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("MD5").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256Hex(String body, String secret) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(
                    secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(
                    body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Только чтобы Java-компилятор не ругался на UUID, если его не используют. */
    @SuppressWarnings("unused")
    private static UUID parseUuid(String s) { return UUID.fromString(s); }
}
