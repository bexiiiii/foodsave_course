package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.userservice.domain.NotificationPreferences;
import kz.foodsave.userservice.domain.NotificationPreferencesRepository;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import kz.foodsave.userservice.domain.UserFavorite;
import kz.foodsave.userservice.domain.UserFavoriteRepository;
import kz.foodsave.userservice.domain.UserSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * GDPR / KZ Закон «О персональных данных».
 *
 * <p><b>Право на доступ</b> ({@code /me/data-export}): возвращает все данные
 * пользователя из user-service. В Phase 6 расширится cross-service запросом:
 * orders/payments/loyalty/reviews/cart — через async parallel gRPC.</p>
 *
 * <p><b>Право на удаление</b> ({@code DELETE /me}): soft-delete сразу
 * (account inactive, login невозможен), полная анонимизация через 30 дней
 * (@Scheduled cron из AnonymizationJob — TODO в Phase 6).</p>
 */
@Service
public class GdprService {

    private static final Logger log = LoggerFactory.getLogger(GdprService.class);

    private final UserAccountRepository accounts;
    private final UserFavoriteRepository favorites;
    private final NotificationPreferencesRepository preferences;
    private final UserSessionRepository sessions;

    public GdprService(UserAccountRepository accounts,
                       UserFavoriteRepository favorites,
                       NotificationPreferencesRepository preferences,
                       UserSessionRepository sessions) {
        this.accounts = accounts;
        this.favorites = favorites;
        this.preferences = preferences;
        this.sessions = sessions;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> export(UUID keycloakUserId) {
        UserAccount user = accounts.findByKeycloakId(keycloakUserId)
                .orElseThrow(() -> new NotFoundException("UserAccount", keycloakUserId.toString()));

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("exportedAt", Instant.now().toString());
        root.put("foodsaveId", user.getFoodsaveId());

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("phone", user.getPhone());
        profile.put("email", user.getEmail());
        profile.put("firstName", user.getFirstName());
        profile.put("lastName", user.getLastName());
        profile.put("locale", user.getLocale());
        profile.put("createdAt", user.getCreatedAt().toString());
        root.put("profile", profile);

        // Favorites
        List<UserFavorite> favs = favorites.findByUserIdOrderByCreatedAtDesc(user.getId());
        root.put("favorites", favs.stream().map(f -> {
            Map<String, Object> m = new HashMap<>();
            m.put("targetType", f.getTargetType().name());
            m.put("targetId", f.getTargetId());
            m.put("createdAt", f.getCreatedAt().toString());
            return m;
        }).toList());

        // Notification preferences
        preferences.findById(user.getId()).ifPresent(p -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("pushEnabled", p.isPushEnabled());
            m.put("smsEnabled", p.isSmsEnabled());
            m.put("emailEnabled", p.isEmailEnabled());
            m.put("geoPushEnabled", p.isGeoPushEnabled());
            m.put("marketingEnabled", p.isMarketingEnabled());
            root.put("notificationPreferences", m);
        });

        // Active sessions count (без чувствительного содержимого — IP/UA отдельно при запросе)
        long activeSessions = sessions.findByUserIdAndRevokedAtIsNull(user.getId()).size();
        root.put("activeSessionsCount", activeSessions);

        // TODO Phase 6: parallel gRPC — orders, payments, loyalty, reviews, cart
        root.put("crossServiceData", Map.of("status", "pending",
                "note", "Full cross-service export (orders/payments/etc.) will be added in Phase 6"));

        return root;
    }

    /**
     * Soft delete:
     *   - UserAccount.deletedAt = NOW, isActive = false
     *   - Все active сессии → revoked
     *   - 30-дневный grace period для отмены удаления
     *   - Через 30 дней async cron job анонимизирует PII (phone/email/name/avatar) (Phase 6)
     */
    @Transactional
    public UserAccount softDelete(UUID keycloakUserId) {
        UserAccount user = accounts.findByKeycloakId(keycloakUserId)
                .orElseThrow(() -> new NotFoundException("UserAccount", keycloakUserId.toString()));

        user.softDelete();
        sessions.revokeAllByUserId(user.getId(), Instant.now(), "gdpr_user_delete");
        log.info("GDPR soft delete: user={} foodsaveId={} — all sessions revoked, anonymization in 30d",
                user.getId(), user.getFoodsaveId());
        // TODO Phase 6: Keycloak Admin API — disable account in Keycloak
        return user;
    }
}
