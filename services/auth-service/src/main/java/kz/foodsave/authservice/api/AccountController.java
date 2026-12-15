package kz.foodsave.authservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.authservice.application.AppleSignInClient;
import kz.foodsave.authservice.application.KeycloakTokenService;
import kz.foodsave.authservice.grpc.UserProvisioningClient;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Удаление аккаунта целиком.
 *
 * <p>Раньше удаление помечало только профиль в user-service: учётка в Keycloak
 * оставалась включённой, и в «удалённый» аккаунт можно было снова войти.
 * Доступ приложения к Apple ID тоже не отзывался, а App Store это требует.</p>
 *
 * <p>Шлюз направляет сюда и {@code DELETE /api/v1/me}, и
 * {@code DELETE /api/v1/users/me} — какой бы из них ни вызвало приложение.</p>
 */
@RestController
@RequestMapping("/api/v1/auth/account")
@Tag(name = "Account", description = "Удаление аккаунта")
public class AccountController {

    private static final Logger log = LoggerFactory.getLogger(AccountController.class);

    private final KeycloakTokenService keycloak;
    private final AppleSignInClient apple;
    private final UserProvisioningClient profiles;

    public AccountController(KeycloakTokenService keycloak, AppleSignInClient apple,
                             UserProvisioningClient profiles) {
        this.keycloak = keycloak;
        this.apple = apple;
        this.profiles = profiles;
    }

    @Operation(summary = "Удалить мой аккаунт",
            description = """
                    Что происходит:
                    - если вход был через Apple — отзывается доступ приложения к Apple ID;
                    - учётная запись блокируется, все сессии завершаются — войти больше нельзя;
                    - профиль помечается удалённым, через 30 дней данные обезличиваются.

                    Ответ 204. После него приложение удаляет токены и открывает экран входа.
                    Те же действия выполняют DELETE /api/v1/me и DELETE /api/v1/users/me.
                    """)
    @DeleteMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> delete() {
        String userId = SecurityUtils.currentKeycloakId()
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "Нужно войти в аккаунт"));

        var appleToken = keycloak.appleToken(userId);
        if (appleToken.isPresent()) {
            boolean revoked = apple.revoke(appleToken.get().refreshToken(), appleToken.get().clientId());
            log.info("Apple access revoke for {}: {}", userId, revoked ? "ok" : "failed");
        }
        if (!profiles.deleteProfile(userId)) {
            // Профиль не пометили — не блокируем учётку, иначе человек потеряет
            // вход, а данные останутся. Пусть повторит.
            throw new FoodSaveException("ACCOUNT_DELETE_FAILED",
                    "Не удалось удалить аккаунт, попробуйте ещё раз");
        }
        keycloak.disableAndLogout(userId);
        log.info("Account deleted by user {}", userId);
        return ResponseEntity.noContent().build();
    }
}
