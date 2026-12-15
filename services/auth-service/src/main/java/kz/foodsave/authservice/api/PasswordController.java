package kz.foodsave.authservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.authservice.application.KeycloakTokenService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "Password")
public class PasswordController {

    private final KeycloakTokenService keycloak;

    public PasswordController(KeycloakTokenService keycloak) {
        this.keycloak = keycloak;
    }

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Size(min = 8, max = 128) String newPassword
    ) {}

    @Operation(summary = "Сменить пароль. Для OTP-юзеров возвращает 409 NO_PASSWORD_FLOW.")
    @PostMapping("/password")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> change(@Valid @RequestBody ChangePasswordRequest req) {
        String userId = SecurityUtils.currentKeycloakId()
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        String username = keycloak.getUsername(userId);
        keycloak.changePassword(userId, username, req.currentPassword(), req.newPassword());
        return ResponseEntity.noContent().build();
    }
}
