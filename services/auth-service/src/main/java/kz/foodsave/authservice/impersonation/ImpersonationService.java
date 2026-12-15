package kz.foodsave.authservice.impersonation;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.application.KeycloakTokenService;
import kz.foodsave.authservice.grpc.PartnerDirectoryClient;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * «Войти как партнёр» — как «log in as» в Stripe/Shopify, но под отдельным служебным аккаунтом.
 *
 * <p>Админ работает в кабинете заведения с полным доступом (меню, боксы, статусы заказов)
 * под аккаунтом «Поддержка FoodSave» этого заведения ({@code support-<partnerId>} в Keycloak,
 * роль PARTNER, {@code partner_id} заведения). Аккаунт заводится при первом входе:
 * у большинства заведений владельца в новой системе ещё нет, а действия поддержки
 * не должны выглядеть как действия владельца.</p>
 *
 * <p>Сессия полная — access + refresh (token exchange), продлевается сама, как обычный вход.
 * Каждый вход пишется в журнал: кто, какое заведение, причина, IP. Права на вход даёт
 * шлюз ({@code partner.impersonate}).</p>
 *
 * <p>Журнал — в Redis (AOF, noeviction): у auth-service нет своей БД.
 * Храним последние {@value #LOG_PER_PARTNER} входов на заведение и
 * {@value #LOG_TOTAL} всего.</p>
 */
@Service
public class ImpersonationService {

    private static final Logger log = LoggerFactory.getLogger(ImpersonationService.class);

    static final String LOG_PARTNER_PREFIX = "impersonation:log:partner:";
    static final String LOG_ALL = "impersonation:log:all";
    static final int LOG_PER_PARTNER = 500;
    static final int LOG_TOTAL = 5000;

    private final KeycloakTokenService keycloak;
    private final PartnerDirectoryClient partners;
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    public ImpersonationService(KeycloakTokenService keycloak, PartnerDirectoryClient partners,
                                StringRedisTemplate redis) {
        this(keycloak, partners, redis, Clock.systemUTC());
    }

    ImpersonationService(KeycloakTokenService keycloak, PartnerDirectoryClient partners,
                         StringRedisTemplate redis, Clock clock) {
        this.keycloak = keycloak;
        this.partners = partners;
        this.redis = redis;
        this.clock = clock;
    }

    public record Grant(String accessToken, String refreshToken, Instant expiresAt, long expiresIn, UUID partnerId,
                        String partnerName, String accountId, String impersonatedBy, boolean readOnly) {}

    public record LogEntry(String id, String adminId, String adminEmail, String partnerId, String partnerName,
                           String ownerUserId, String reason, String ip, Instant startedAt, Instant expiresAt) {}

    public Grant start(String adminId, String adminEmail, UUID partnerId, String reason, String ip) {
        PartnerDirectoryClient.PartnerOwner partner = partners.find(partnerId)
                .orElseThrow(() -> new NotFoundException("Partner", partnerId.toString()));
        String accountId = keycloak.ensureSupportAccount(partnerId.toString(), partner.partnerName());
        if (accountId.equals(adminId)) {
            throw new FoodSaveException("IMPERSONATION_FORBIDDEN", "Нельзя входить от своего же имени");
        }
        OtpDtos.TokenResponse token = keycloak.issueImpersonationSession(accountId);
        if (token.accessToken() == null || token.accessToken().isBlank()) {
            throw new FoodSaveException("IMPERSONATION_UNAVAILABLE", "Keycloak не выдал токен для входа в кабинет");
        }
        Map<String, Object> claims = claimsOf(token.accessToken());
        Instant now = clock.instant();
        Instant expiresAt = claims.get("exp") instanceof Number n
                ? Instant.ofEpochSecond(n.longValue())
                : now.plusSeconds(token.expiresIn());
        // Сначала журнал, и лишь затем токен уходит админу.
        LogEntry entry = new LogEntry(UUID.randomUUID().toString(), adminId, adminEmail, partnerId.toString(),
                partner.partnerName(), accountId, reason.trim(), ip, now, expiresAt);
        String line;
        try {
            line = json.writeValueAsString(toMap(entry));
        } catch (Exception e) {
            throw new FoodSaveException("IMPERSONATION_AUDIT_FAILED", "Не удалось записать журнал входа");
        }
        redis.opsForList().leftPush(LOG_PARTNER_PREFIX + partnerId, line);
        redis.opsForList().trim(LOG_PARTNER_PREFIX + partnerId, 0, LOG_PER_PARTNER - 1);
        redis.opsForList().leftPush(LOG_ALL, line);
        redis.opsForList().trim(LOG_ALL, 0, LOG_TOTAL - 1);
        log.info("IMPERSONATION_START admin={} partner={} account={} ip={} reason=\"{}\"",
                adminId, partnerId, accountId, ip, entry.reason());
        return new Grant(token.accessToken(), token.refreshToken(), expiresAt,
                Math.max(0, Duration.between(now, expiresAt).toSeconds()),
                partnerId, partner.partnerName(), accountId, adminId, false);
    }

    /** Журнал входов: по заведению или все, новые сверху. */
    public List<LogEntry> log(UUID partnerId, int limit) {
        int size = Math.clamp(limit, 1, 500);
        String key = partnerId == null ? LOG_ALL : LOG_PARTNER_PREFIX + partnerId;
        List<String> raw = redis.opsForList().range(key, 0, size - 1);
        if (raw == null) return List.of();
        List<LogEntry> out = new ArrayList<>(raw.size());
        for (String line : raw) {
            try {
                Map<String, String> m = json.readValue(line, new TypeReference<Map<String, String>>() {});
                out.add(new LogEntry(m.get("id"), m.get("adminId"), m.get("adminEmail"), m.get("partnerId"),
                        m.get("partnerName"), m.get("ownerUserId"), m.get("reason"), m.get("ip"),
                        parseInstant(m.get("startedAt")), parseInstant(m.get("expiresAt"))));
            } catch (Exception e) {
                log.warn("Skipping unreadable impersonation log entry: {}", e.getMessage());
            }
        }
        return out;
    }

    private static Map<String, String> toMap(LogEntry e) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("adminId", e.adminId());
        m.put("adminEmail", e.adminEmail());
        m.put("partnerId", e.partnerId());
        m.put("partnerName", e.partnerName());
        m.put("ownerUserId", e.ownerUserId());
        m.put("reason", e.reason());
        m.put("ip", e.ip());
        m.put("startedAt", e.startedAt().toString());
        m.put("expiresAt", e.expiresAt().toString());
        return m;
    }

    private static Instant parseInstant(String value) {
        return value == null ? null : Instant.parse(value);
    }


    /**
     * Payload токена без проверки подписи: токен только что пришёл от Keycloak
     * по внутреннему каналу, нам нужны лишь jti, exp и scope.
     */
    Map<String, Object> claimsOf(String accessToken) {
        try {
            String[] parts = accessToken.split("\\.");
            byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
            return json.readValue(new String(payload, StandardCharsets.UTF_8),
                    new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            throw new FoodSaveException("IMPERSONATION_UNAVAILABLE", "Не удалось прочитать токен владельца");
        }
    }
}
