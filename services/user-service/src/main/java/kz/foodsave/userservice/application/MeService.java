package kz.foodsave.userservice.application;

import kz.foodsave.proto.loyalty.GetScoreRequest;
import kz.foodsave.proto.loyalty.ScoreResponse;
import kz.foodsave.proto.partner.GetByKeycloakUserIdRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import kz.foodsave.userservice.grpc.MeGrpcClients;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.domain.exception.ConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Агрегатор для GET /api/v1/me — главный endpoint shell-detector.
 * Параллельно ходит в partner-service и loyalty-service.
 */
@Service
public class MeService {

    private static final Logger log = LoggerFactory.getLogger(MeService.class);

    private final UserAccountRepository accounts;
    private final MeGrpcClients grpc;

    public MeService(UserAccountRepository accounts, MeGrpcClients grpc) {
        this.accounts = accounts;
        this.grpc = grpc;
    }

    public record MeProfile(
            UUID userId,
            String foodsaveId,
            String phone,
            String email,
            String fullName,
            String avatarUrl,
            String locale,
            String primaryContext,
            List<String> availableContexts,
            List<String> roles,
            PartnerSummary partner,    // null если не партнёр
            Map<String, Boolean> capabilities,
            int unreadNotifications,
            long loyaltyScore,
            String loyaltyLevel,
            String minAppVersion,
            int trustScore,
            String trustBand,
            Instant restrictedUntil,
            boolean telegramLinked
    ) {}

    public record PartnerSummary(UUID id, String name, String status, String staffRole) {}

    public record IdentityClaims(
            String foodsaveId,
            String phone,
            String email,
            String firstName,
            String lastName,
            String locale,
            String telegramUserId
    ) {}

    @Transactional
    public MeProfile resolve(UUID keycloakUserId, List<String> jwtRoles, IdentityClaims identity) {
        UserAccount user = accounts.findByKeycloakId(keycloakUserId)
                .orElseGet(() -> provision(keycloakUserId, identity));
        linkTelegramIdentity(user, identity.telegramUserId());

        // 1. partner info (если есть PARTNER_* в roles)
        PartnerSummary partnerSummary = null;
        String staffRole = null;
        if (containsAny(jwtRoles, "PARTNER", "PARTNER_OWNER", "PARTNER_MANAGER", "PARTNER_STAFF")) {
            try {
                PartnerResponse p = grpc.partner().withDeadlineAfter(2, TimeUnit.SECONDS)
                        .getPartnerByKeycloakUserId(GetByKeycloakUserIdRequest.newBuilder()
                                .setKeycloakUserId(keycloakUserId.toString())
                                .build());
                if (p != null && !p.getId().isBlank()) {
                    staffRole = mapStaffRole(jwtRoles);
                    partnerSummary = new PartnerSummary(
                            UUID.fromString(p.getId()), p.getName(), p.getStatus().name(), staffRole);
                }
            } catch (Exception e) {
                log.debug("partner lookup skipped for user {}: {}", keycloakUserId, e.getMessage());
            }
        }

        // 2. loyalty score (для customer + всех ролей опционально)
        long points = 0;
        String level = "NEWCOMER";
        if (jwtRoles.contains("CUSTOMER")) {
            try {
                ScoreResponse s = grpc.loyalty().withDeadlineAfter(2, TimeUnit.SECONDS)
                        .getScore(GetScoreRequest.newBuilder().setUserId(user.getId().toString()).build());
                points = s.getPoints();
                level = s.getLevel();
            } catch (Exception e) {
                log.debug("loyalty lookup skipped: {}", e.getMessage());
            }
        }

        // 3. контексты
        List<String> contexts = new ArrayList<>();
        if (jwtRoles.contains("CUSTOMER")) contexts.add("CUSTOMER");
        if (partnerSummary != null) contexts.add("PARTNER");
        if (containsAny(jwtRoles, "ADMIN", "SUPER_ADMIN")) contexts.add("ADMIN");
        String primary = contexts.isEmpty() ? "CUSTOMER" : contexts.get(0);

        // 4. capabilities
        Map<String, Boolean> caps = capabilities(jwtRoles, staffRole);

        return new MeProfile(
                user.getId(),
                user.getFoodsaveId(),
                user.getPhone(),
                user.getEmail(),
                buildFullName(user),
                user.getAvatarUrl(),
                user.getLocale(),
                primary,
                contexts,
                jwtRoles,
                partnerSummary,
                caps,
                0,               // TODO: notification-service GetUnreadCount RPC (Phase 5)
                points,
                level,
                "1.0.0",         // TODO: feature-flag сервис в Phase 5
                user.getTrustScore(),
                user.trustBand().name(),
                user.getRestrictedUntil(),
                user.getTelegramUserId() != null
        );
    }

    /**
     * A Telegram id can only arrive as a verified claim from Keycloak. A
     * client cannot attach an arbitrary Telegram account to itself by calling
     * a public profile endpoint.
     */
    private void linkTelegramIdentity(UserAccount user, String telegramUserId) {
        if (telegramUserId == null || telegramUserId.isBlank()
                || telegramUserId.equals(user.getTelegramUserId())) return;
        accounts.findByTelegramUserId(telegramUserId).ifPresent(existing -> {
            if (!existing.getId().equals(user.getId())) {
                throw new ConflictException("TELEGRAM_IDENTITY_IN_USE",
                        "Telegram account is already linked to another FoodSave user");
            }
        });
        user.setTelegramUserId(telegramUserId);
    }

    /** Links a Telegram subject only after its WebApp signature was verified. */
    @Transactional
    public void linkVerifiedTelegramIdentity(UUID keycloakUserId, String telegramUserId) {
        UserAccount user = accounts.findByKeycloakId(keycloakUserId)
                .orElseThrow(() -> new NotFoundException("UserAccount", keycloakUserId.toString()));
        linkTelegramIdentity(user, telegramUserId);
    }

    private UserAccount provision(UUID keycloakUserId, IdentityClaims identity) {
        String foodsaveId = identity.foodsaveId();
        if (foodsaveId == null || foodsaveId.isBlank()) {
            foodsaveId = "FS-KZ-%06d".formatted(accounts.nextFoodsaveIdSequence());
        }
        String locale = identity.locale();
        if (locale == null || locale.isBlank()) locale = "ru";

        accounts.createFromIdentityIfAbsent(
                UUID.randomUUID(), keycloakUserId, foodsaveId,
                identity.phone(), identity.email(), identity.firstName(), identity.lastName(), locale);
        log.info("Provisioned local account for Keycloak user {}", keycloakUserId);
        return accounts.findByKeycloakId(keycloakUserId)
                .orElseThrow(() -> new NotFoundException("UserAccount", keycloakUserId.toString()));
    }

    private static String mapStaffRole(List<String> roles) {
        if (roles.contains("PARTNER_OWNER")) return "PARTNER_OWNER";
        if (roles.contains("PARTNER_MANAGER")) return "PARTNER_MANAGER";
        if (roles.contains("PARTNER_STAFF")) return "PARTNER_STAFF";
        if (roles.contains("PARTNER")) return "PARTNER_OWNER";   // legacy single role
        return null;
    }

    private static Map<String, Boolean> capabilities(List<String> roles, String staffRole) {
        Map<String, Boolean> c = new HashMap<>();
        boolean isOwner = "PARTNER_OWNER".equals(staffRole);
        boolean isManager = "PARTNER_MANAGER".equals(staffRole);
        boolean isStaff = "PARTNER_STAFF".equals(staffRole);
        boolean isAdmin = roles.contains("ADMIN") || roles.contains("SUPER_ADMIN");
        boolean isSuper = roles.contains("SUPER_ADMIN");

        c.put("canManageStaff", isOwner);
        c.put("canEditMenu", isOwner || isManager);
        c.put("canEditBoxes", isOwner || isManager);
        c.put("canValidateOrderCode", isOwner || isManager || isStaff);
        c.put("canViewFinances", isOwner);
        c.put("canRequestPayout", isOwner);
        c.put("canEditPayoutAccount", isOwner);
        c.put("canViewPartnerAnalytics", isOwner || isManager || isAdmin);
        c.put("canApprovePartners", isAdmin);
        c.put("canApprovePayoutsSmall", isAdmin);          // ≤ 500k
        c.put("canApprovePayoutsLarge", isSuper);          // > 500k (step-up)
        c.put("canEditGlobalCommission", isSuper);
        c.put("canEditAdminUsers", isSuper);
        c.put("canRevokeAllSessions", isSuper);
        c.put("canViewAuditLog", isAdmin);
        c.put("canManageFeatureFlags", isSuper);
        return c;
    }

    private static boolean containsAny(List<String> roles, String... any) {
        for (String r : any) if (roles.contains(r)) return true;
        return false;
    }

    private static String buildFullName(UserAccount u) {
        String first = u.getFirstName() == null ? "" : u.getFirstName();
        String last = u.getLastName() == null ? "" : u.getLastName();
        String full = (first + " " + last).trim();
        return full.isEmpty() ? null : full;
    }
}
