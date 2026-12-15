package kz.foodsave.authservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.application.KeycloakTokenService;
import kz.foodsave.authservice.application.OtpService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Authentication & OTP")
public class AuthController {

    private final OtpService otpService;
    private final KeycloakTokenService tokenService;
    private final kz.foodsave.authservice.grpc.UserProvisioningClient profiles;

    public AuthController(OtpService otpService, KeycloakTokenService tokenService,
                          kz.foodsave.authservice.grpc.UserProvisioningClient profiles) {
        this.otpService = otpService;
        this.tokenService = tokenService;
        this.profiles = profiles;
    }

    @Operation(summary = "Send OTP via email (Resend). Rate-limited 3/5min per phone. " +
            "SMS OTP temporarily disabled; phone stored as account identifier.")
    @PostMapping("/otp/send")
    public ResponseEntity<OtpDtos.SendOtpResponse> sendOtp(@Valid @RequestBody OtpDtos.SendOtpRequest req) {
        otpService.sendOtp(req.phone(), req.email(), req.locale());
        return ResponseEntity.ok(new OtpDtos.SendOtpResponse("OTP sent to email", 60));
    }

    @Operation(summary = "Verify OTP and issue Keycloak access/refresh tokens")
    @PostMapping("/otp/verify")
    public ResponseEntity<OtpDtos.TokenResponse> verifyOtp(@Valid @RequestBody OtpDtos.VerifyOtpRequest req) {
        if (!otpService.verifyOtp(req.phone(), req.email(), req.code())) {
            throw new FoodSaveException("OTP_INVALID", "Invalid OTP code");
        }
        OtpDtos.TokenResponse tokens = tokenService.issueTokensForPhone(req.phone(), req.email());
        // Профиль в user-service заводим на входе, а не лениво при первом запросе.
        tokenService.findByUsername(req.phone())
                .ifPresent(user -> profiles.ensure(user.getId(), req.phone(), req.email(), "ru"));
        return ResponseEntity.ok(tokens);
    }

    /**
     * {@code login} — email или телефон, без разницы: у OTP-аккаунтов keycloak
     * username это телефон, у зарегистрированных — email, и разбираться в этом
     * должен сервер, а не клиент. Поле {@code email} оставлено для старых клиентов.
     */
    public record LoginRequest(
            String login,
            String email,
            @jakarta.validation.constraints.NotBlank String password) {

        String identifier() {
            if (login != null && !login.isBlank()) return login;
            if (email != null && !email.isBlank()) return email;
            throw new FoodSaveException("BAD_REQUEST", "Укажите email или телефон");
        }
    }

    @Operation(summary = "Вход по email или телефону с паролем")
    @PostMapping("/login")
    public ResponseEntity<OtpDtos.TokenResponse> login(@Valid @RequestBody LoginRequest req) {
        // Телефон живёт в профиле user-service: Keycloak с User Profile теряет
        // unmanaged-атрибуты, поэтому искать номер там бесполезно.
        String identifier = req.identifier();
        String username = identifier.startsWith("+")
                ? profiles.emailByPhone(identifier).orElse(identifier)
                : tokenService.resolveUsername(identifier);
        return ResponseEntity.ok(tokenService.loginWithPassword(username, req.password()));
    }

    @Operation(summary = "Refresh access token")
    @PostMapping("/token/refresh")
    public ResponseEntity<OtpDtos.TokenResponse> refresh(@Valid @RequestBody OtpDtos.RefreshTokenRequest req) {
        return ResponseEntity.ok(tokenService.refresh(req.refreshToken()));
    }

    @Operation(summary = "Logout (revoke refresh token in Keycloak)")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody OtpDtos.LogoutRequest req) {
        tokenService.logout(req.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Выйти со всех устройств. Требует JWT + step-up (X-Step-Up).")
    @org.springframework.web.bind.annotation.PostMapping("/logout/all")
    @org.springframework.security.access.prepost.PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> logoutAll() {
        String userId = kz.foodsave.shared.security.SecurityUtils.currentKeycloakId()
                .orElseThrow(() -> new kz.foodsave.shared.domain.exception.FoodSaveException(
                        "UNAUTHENTICATED", "No JWT"));
        // Step-up enforcement выполняется фильтром shared-security/stepup (X-Step-Up header).
        tokenService.logoutAllSessions(userId);
        return ResponseEntity.noContent().build();
    }
}
