package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.partnerservice.api.dto.PartnerApplicationDtos;
import kz.foodsave.partnerservice.application.PartnerApplicationService;
import kz.foodsave.partnerservice.domain.PartnerApplication;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/partner-applications")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Partner applications (Admin)")
public class PartnerApplicationAdminController {

    private final PartnerApplicationService applications;

    public PartnerApplicationAdminController(PartnerApplicationService applications) {
        this.applications = applications;
    }

    @Operation(summary = "Заявки заведений, новые сверху")
    @GetMapping
    public ResponseEntity<List<PartnerApplicationDtos.ApplicationResponse>> list(
            @RequestParam(required = false) PartnerApplication.Status status,
            @RequestParam(defaultValue = "200") int limit) {
        return ResponseEntity.ok(applications.list(status, limit).stream()
                .map(PartnerApplicationDtos.ApplicationResponse::from).toList());
    }

    @GetMapping("/{id}")
    public ResponseEntity<PartnerApplicationDtos.ApplicationResponse> get(@PathVariable UUID id) {
        return ResponseEntity.ok(PartnerApplicationDtos.ApplicationResponse.from(applications.byId(id)));
    }

    @Operation(summary = "Сменить статус",
            description = "Здесь только CONTACTED («Связались»). Принять и отклонить — "
                    + "отдельными действиями: они заводят заведение / удаляют аккаунт заявителя.")
    @PatchMapping("/{id}")
    public ResponseEntity<PartnerApplicationDtos.ApplicationResponse> setStatus(
            @PathVariable UUID id, @Valid @RequestBody PartnerApplicationDtos.StatusRequest req) {
        if (req.status() != PartnerApplication.Status.CONTACTED) {
            throw new FoodSaveException("BAD_REQUEST",
                    "Use /approve or /reject for " + req.status());
        }
        return ResponseEntity.ok(PartnerApplicationDtos.ApplicationResponse.from(
                applications.markContacted(id, adminId())));
    }

    @Operation(summary = "Принять: создать заведение и включить вход владельцу")
    @PostMapping("/{id}/approve")
    public ResponseEntity<PartnerApplicationDtos.ApplicationResponse> approve(
            @PathVariable UUID id, @Valid @RequestBody(required = false) PartnerApplicationDtos.ApproveRequest req) {
        return ResponseEntity.ok(PartnerApplicationDtos.ApplicationResponse.from(
                applications.approve(id, req, adminId())));
    }

    @Operation(summary = "Отклонить с причиной: аккаунт заявителя удаляется, ему уходит письмо")
    @PostMapping("/{id}/reject")
    public ResponseEntity<PartnerApplicationDtos.ApplicationResponse> reject(
            @PathVariable UUID id, @Valid @RequestBody PartnerApplicationDtos.RejectRequest req) {
        return ResponseEntity.ok(PartnerApplicationDtos.ApplicationResponse.from(
                applications.reject(id, req.reason(), adminId())));
    }

    private static UUID adminId() {
        return SecurityUtils.currentKeycloakId().map(s -> {
            try { return UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
        }).orElse(null);
    }
}
