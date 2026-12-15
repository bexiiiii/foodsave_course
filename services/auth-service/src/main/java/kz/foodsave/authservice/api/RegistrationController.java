package kz.foodsave.authservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.application.RegistrationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Регистрация покупателя по email и паролю.
 *
 * <p>Отличается от {@code /auth/otp/*}: там вход без пароля, аккаунт заводится
 * самим фактом входа. Здесь человек задаёт пароль, указывает имя и телефон,
 * а email подтверждается кодом из письма.</p>
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Authentication & OTP")
public class RegistrationController {

    private final RegistrationService registration;

    public RegistrationController(RegistrationService registration) {
        this.registration = registration;
    }

    // ────────────────────────── DTO ──────────────────────────

    public record RegisterRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 128, message = "Пароль от 8 символов") String password,
            @NotBlank @Size(max = 100) String firstName,
            @Size(max = 100) String lastName,
            @NotBlank @Pattern(regexp = "^\\+7\\d{10}$", message = "Телефон в формате +7XXXXXXXXXX")
            String phone,
            String locale
    ) {}

    public record EmailRequest(@NotBlank @Email String email, String locale) {}

    public record ConfirmRequest(
            @NotBlank @Email String email,
            /** Пробелы и разделители вычищаются на сервере — см. RegistrationService. */
            @NotBlank @Size(max = 32) String code,
            /** Необязателен: токены вернём в любом случае. */
            String password
    ) {}

    public record ResetConfirmRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(max = 32) String code,
            @NotBlank @Size(min = 8, max = 128, message = "Пароль от 8 символов") String newPassword
    ) {}

    /** {@code retryAfterSeconds} — через сколько можно запросить код повторно. */
    public record CodeSentResponse(String message, int retryAfterSeconds) {}

    // ────────────────────────── регистрация ──────────────────────────

    @Operation(summary = "Регистрация покупателя: email, пароль, имя, телефон. Код подтверждения уходит на почту.")
    @PostMapping("/register")
    public ResponseEntity<CodeSentResponse> register(@Valid @RequestBody RegisterRequest req) {
        int retryAfter = registration.startRegistration(
                req.email(), req.password(), req.firstName(), req.lastName(), req.phone(), req.locale());
        return ResponseEntity.ok(new CodeSentResponse("Код подтверждения отправлен на почту", retryAfter));
    }

    @Operation(summary = "Повторно отправить код подтверждения (не чаще одного раза в интервал)")
    @PostMapping("/register/resend")
    public ResponseEntity<CodeSentResponse> resend(@Valid @RequestBody EmailRequest req) {
        int retryAfter = registration.resendRegistrationCode(req.email(), req.locale());
        return ResponseEntity.ok(new CodeSentResponse("Код отправлен повторно", retryAfter));
    }

    @Operation(summary = "Подтвердить email кодом. В ответе токены — с паролем или без него.")
    @PostMapping("/register/verify")
    public ResponseEntity<OtpDtos.TokenResponse> verify(@Valid @RequestBody ConfirmRequest req) {
        OtpDtos.TokenResponse tokens = registration.confirmRegistration(req.email(), req.code(), req.password());
        return tokens == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(tokens);
    }

    // ────────────────────────── сброс пароля ──────────────────────────

    @Operation(summary = "Запросить код для сброса пароля. Ответ одинаков независимо от того, "
            + "зарегистрирован ли email — иначе ручка выдавала бы базу пользователей.")
    @PostMapping("/password/reset/request")
    public ResponseEntity<CodeSentResponse> requestReset(@Valid @RequestBody EmailRequest req) {
        int retryAfter = registration.requestPasswordReset(req.email(), req.locale());
        return ResponseEntity.ok(new CodeSentResponse(
                "Если аккаунт существует, код отправлен на почту", retryAfter));
    }

    @Operation(summary = "Задать новый пароль по коду из письма. Все активные сессии завершаются.")
    @PostMapping("/password/reset/confirm")
    public ResponseEntity<Void> confirmReset(@Valid @RequestBody ResetConfirmRequest req) {
        registration.confirmPasswordReset(req.email(), req.code(), req.newPassword());
        return ResponseEntity.noContent().build();
    }
}
