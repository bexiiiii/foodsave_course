package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.domain.UserSession;
import kz.foodsave.userservice.domain.UserSessionRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "User Sessions")
public class SessionController {

    private final UserSessionRepository sessions;
    private final kz.foodsave.userservice.domain.UserAccountRepository users;

    public SessionController(UserSessionRepository sessions,
                             kz.foodsave.userservice.domain.UserAccountRepository users) {
        this.sessions = sessions;
        this.users = users;
    }

    public record SessionResponse(
            UUID id, String deviceName, String deviceOs,
            String appVersion, String appContext,
            String ipAddress, Instant lastSeenAt, Instant createdAt
    ) {
        static SessionResponse from(UserSession s) {
            return new SessionResponse(s.getId(), s.getDeviceName(), s.getDeviceOs(),
                    s.getAppVersion(), s.getAppContext(), s.getIpAddress(),
                    s.getLastSeenAt(), s.getCreatedAt());
        }
    }

    @Operation(summary = "My active sessions across devices")
    @GetMapping("/me/sessions")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<SessionResponse>> mySessions() {
        UUID userId = currentUserId();
        return ResponseEntity.ok(sessions.findByUserIdAndRevokedAtIsNull(userId)
                .stream().map(SessionResponse::from).toList());
    }

    @Operation(summary = "Revoke a specific session (logout from device)")
    @DeleteMapping("/me/sessions/{id}")
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public ResponseEntity<Void> revokeOwn(@PathVariable UUID id) {
        UUID userId = currentUserId();
        UserSession s = sessions.findById(id)
                .orElseThrow(() -> new FoodSaveException("NOT_FOUND", "Session not found"));
        if (!s.getUserId().equals(userId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your session");
        }
        s.revoke("user_revoked");
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Kill switch — revoke all my sessions (e.g. lost device)")
    @PostMapping("/me/logout-all-devices")
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public ResponseEntity<Void> logoutAll() {
        UUID userId = currentUserId();
        sessions.revokeAllByUserId(userId, Instant.now(), "user_logout_all");
        // TODO Phase 5: вызвать Keycloak Admin API чтобы инвалидировать все Keycloak sessions
        return ResponseEntity.noContent().build();
    }

    /**
     * SUPER_ADMIN: завершить все сессии покупателя.
     *
     * Step-up (X-Step-Up) здесь больше не требуется: в админке нет UI для OTP-
     * подтверждения, а доступ уже ограничен ролью SUPER_ADMIN на шлюзе и здесь.
     * {@code id} — Keycloak id или внутренний id учётной записи.
     */
    @Operation(summary = "SUPER_ADMIN: revoke all sessions of given user")
    @PostMapping("/admin/users/{id}/revoke-all-sessions")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public ResponseEntity<Void> revokeAllForUser(@PathVariable UUID id) {
        UUID keycloakId = users.findById(id)
                .map(kz.foodsave.userservice.domain.UserAccount::getKeycloakId)
                .orElse(id);
        sessions.revokeAllByUserId(keycloakId, Instant.now(), "admin_revoke");
        return ResponseEntity.noContent().build();
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
