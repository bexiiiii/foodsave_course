package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.partnerservice.api.dto.PartnerDtos;
import kz.foodsave.partnerservice.application.PartnerService;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/partners")
@Tag(name = "Partners")
public class PartnerController {

    private final PartnerService partners;

    public PartnerController(PartnerService partners) {
        this.partners = partners;
    }

    @Operation(summary = "Register as partner (PARTNER role)", tags = "Onboarding")
    @PostMapping("/register")
    @PreAuthorize("hasRole('PARTNER')")
    public ResponseEntity<PartnerDtos.PartnerResponse> register(@Valid @RequestBody PartnerDtos.RegisterRequest req) {
        UUID keycloakId = currentKeycloakId();
        Partner p = partners.register(keycloakId, req);
        return ResponseEntity.ok(PartnerDtos.PartnerResponse.from(p));
    }



    @Operation(summary = "Профиль моего заведения")
    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<PartnerDtos.PartnerResponse> me() {
        return ResponseEntity.ok(PartnerDtos.PartnerResponse.from(partners.byKeycloakId(currentKeycloakId())));
    }

    @Operation(summary = "Update my partner profile")
    @PutMapping("/me")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<PartnerDtos.PartnerResponse> updateMe(@Valid @RequestBody PartnerDtos.UpdateRequest req) {
        Partner p = partners.update(currentKeycloakId(), req);
        return ResponseEntity.ok(PartnerDtos.PartnerResponse.from(p));
    }

    @Operation(summary = "My moderation status", tags = "Onboarding")
    @GetMapping("/me/status")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<PartnerDtos.StatusResponse> myStatus() {
        Partner p = partners.byKeycloakId(currentKeycloakId());
        return ResponseEntity.ok(new PartnerDtos.StatusResponse(p.getStatus(), p.isActive()));
    }

    private static UUID currentKeycloakId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
    }
}
