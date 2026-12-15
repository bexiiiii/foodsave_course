package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * §15.6 — экран профиля Customer App.
 * Endpoint /me/personal, /me/locale, /legal/privacy-policy, /support/help-center.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Profile")
public class ProfileController {

    private static final String PRIVACY_VERSION = "1.0.0";
    private static final java.time.Instant PRIVACY_UPDATED = java.time.Instant.parse("2026-01-01T00:00:00Z");

    private final kz.foodsave.userservice.application.UserService users;
    private final kz.foodsave.userservice.application.CmsService cms;

    public ProfileController(kz.foodsave.userservice.application.UserService users,
                             kz.foodsave.userservice.application.CmsService cms) {
        this.users = users;
        this.cms = cms;
    }

    public record PersonalPatch(
            @Size(max = 100) String firstName,
            @Size(max = 100) String lastName,
            @Email @Size(max = 255) String email,
            /** Номер для связи по заказам (без SMS): только если своего подтверждённого нет. */
            @Size(max = 24) String phone
    ) {}

    public record LocalePatch(
            @NotBlank @Pattern(regexp = "^(ru|kz|en)$", message = "locale must be ru|kz|en") String locale
    ) {}

    public record PersonalResponse(UUID id, String firstName, String lastName, String email,
                                   String phone, String locale, boolean phoneVerified) {
        static PersonalResponse from(UserAccount u) {
            return new PersonalResponse(u.getId(), u.getFirstName(), u.getLastName(),
                    u.getEmail(), u.getPhone(), u.getLocale(),
                    u.isPhoneVerified() && u.getPhone() != null && !u.getPhone().isBlank());
        }
    }

    @Operation(summary = "Получить персональную информацию")
    @GetMapping("/me/personal")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<PersonalResponse> personal() {
        return ResponseEntity.ok(PersonalResponse.from(currentAccount()));
    }

    @Operation(summary = "Изменить персональную информацию. email менять — нужно подтвердить через OTP-link (TODO).")
    @PatchMapping("/me/personal")
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public ResponseEntity<PersonalResponse> personal(@Valid @RequestBody PersonalPatch req) {
        UserAccount u = currentAccount();
        if (req.firstName() != null) u.setFirstName(req.firstName());
        if (req.lastName()  != null) u.setLastName(req.lastName());
        if (req.email()     != null) u.setEmail(req.email());
        // Подтверждённый номер (вход по SMS) здесь не меняется — только через step-up + OTP.
        // Без номера (вход через Google/Apple) или с неподтверждённым — можно вписать свой.
        if (req.phone() != null) users.setContactPhone(u, req.phone());
        return ResponseEntity.ok(PersonalResponse.from(u));
    }

    @Operation(summary = "Изменить язык интерфейса (попадает в JWT claim после refresh)")
    @PatchMapping("/me/locale")
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public ResponseEntity<PersonalResponse> locale(@Valid @RequestBody LocalePatch req) {
        UserAccount u = currentAccount();
        u.setLocale(req.locale());
        return ResponseEntity.ok(PersonalResponse.from(u));
    }

    @Operation(summary = "Политика конфиденциальности — версионирована, при major-bump требует re-acceptance.")
    @GetMapping("/legal/privacy-policy")
    public ResponseEntity<Map<String, Object>> privacy(
            @RequestParam(required = false, defaultValue = "ru") String locale) {
        // Текст из CMS (редактируется через PUT /admin/content); если там пусто — заглушка.
        try {
            var content = cms.get("privacy-policy", locale.toLowerCase());
            return ResponseEntity.ok(Map.of(
                    "html", content.getBody(),
                    "title", content.getTitle() == null ? "Политика конфиденциальности" : content.getTitle(),
                    "version", "1." + content.getVersion() + ".0",
                    "updatedAt", content.getUpdatedAt().toString(),
                    "locale", content.getLocale()));
        } catch (kz.foodsave.shared.domain.exception.NotFoundException ignored) {
            // ниже — встроенный текст
        }
        String html = switch (locale.toLowerCase()) {
            case "kz" -> "<h1>Құпиялылық саясаты</h1><p>Платформа FoodSave...</p>";
            case "en" -> "<h1>Privacy policy</h1><p>FoodSave platform...</p>";
            default   -> "<h1>Политика конфиденциальности</h1><p>Платформа FoodSave...</p>";
        };
        return ResponseEntity.ok(Map.of(
                "html", html,
                "version", PRIVACY_VERSION,
                "updatedAt", PRIVACY_UPDATED.toString(),
                "locale", locale));
    }

    @Operation(summary = "Справочный центр — секции FAQ + контакты", tags = "Contact support")
    @GetMapping("/support/help-center")
    public ResponseEntity<Map<String, Object>> helpCenter(
            @RequestParam(required = false, defaultValue = "ru") String locale) {
        // TODO Phase 3: данные из file-service / CMS.
        List<Map<String, Object>> sections = List.of(
                Map.of("title", localize(locale, "Начало работы", "Бастау", "Getting started"),
                       "articles", List.of(
                               Map.of("slug", "first-order",
                                      "title", localize(locale, "Первый заказ", "Алғашқы тапсырыс", "First order")))),
                Map.of("title", localize(locale, "Оплата и возврат", "Төлем және қайтару", "Payments & refunds"),
                       "articles", List.of(
                               Map.of("slug", "refund",
                                      "title", localize(locale, "Как сделать возврат", "Қайтару тәртібі", "How to refund"))))
        );
        return ResponseEntity.ok(Map.of(
                "sections", sections,
                "contact", Map.of("email", "support@foodsave.kz", "phone", "+7 700 000 00 00")));
    }

    // ────────────────────────── helpers ──────────────────────────

    private UserAccount currentAccount() {
        UUID kcId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        return users.byKeycloakId(kcId);
    }

    private static String localize(String locale, String ru, String kz, String en) {
        return switch (locale.toLowerCase()) {
            case "kz" -> kz;
            case "en" -> en;
            default   -> ru;
        };
    }
}
