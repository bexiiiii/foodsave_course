package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.application.MeService;
import kz.foodsave.userservice.application.TelegramIdentityService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "Me — shell detector")
public class MeController {

    private final MeService me;
    private final TelegramIdentityService telegram;

    public MeController(MeService me, TelegramIdentityService telegram) {
        this.me = me;
        this.telegram = telegram;
    }

    public record SwitchContextRequest(@NotBlank String context) {}
    public record SwitchContextResponse(String activeContext) {}
    public record TelegramLinkRequest(@NotBlank @jakarta.validation.constraints.Size(max = 4096) String initData) {}
    public record TelegramLinkResponse(boolean linked) {}

    @Operation(summary = "Aggregated profile for shell detection (FoodSave Pro home)")
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<MeService.MeProfile> get() {
        Jwt jwt = SecurityUtils.currentJwt()
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        UUID keycloakId = UUID.fromString(jwt.getSubject());
        var identity = new MeService.IdentityClaims(
                jwt.getClaimAsString("foodsave_id"),
                jwt.getClaimAsString("phone_number"),
                jwt.getClaimAsString("email"),
                jwt.getClaimAsString("given_name"),
                jwt.getClaimAsString("family_name"),
                jwt.getClaimAsString("locale"),
                jwt.getClaimAsString("telegram_id")
        );
        return ResponseEntity.ok(me.resolve(keycloakId, currentRoles(), identity));
    }

    @Operation(summary = "Switch active context for multi-role users (returns just the active context name)")
    @PostMapping("/switch-context")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<SwitchContextResponse> switchContext(@Valid @RequestBody SwitchContextRequest req) {
        // В Phase 5: вызвать Keycloak Admin API чтобы выдать новый JWT с claim active_context.
        // Сейчас — frontend сохраняет выбор локально и шлёт его как X-Active-Context header.
        return ResponseEntity.ok(new SwitchContextResponse(req.context()));
    }

    @Operation(summary = "Привязать Telegram к текущему FoodSave-аккаунту")
    @PostMapping("/identities/telegram")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<TelegramLinkResponse> linkTelegram(
            @Valid @RequestBody TelegramLinkRequest request) {
        UUID keycloakId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        me.linkVerifiedTelegramIdentity(keycloakId,
                telegram.verifiedTelegramUserId(request.initData()));
        return ResponseEntity.ok(new TelegramLinkResponse(true));
    }

    private static List<String> currentRoles() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) return List.of();
        return a.getAuthorities().stream()
                .map(g -> g.getAuthority())
                .filter(s -> s.startsWith("ROLE_"))
                .map(s -> s.substring(5))
                .toList();
    }
}
