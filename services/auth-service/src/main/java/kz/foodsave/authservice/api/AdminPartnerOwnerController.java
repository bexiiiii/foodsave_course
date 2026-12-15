package kz.foodsave.authservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.authservice.application.KeycloakTokenService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Provisioning владельца при ручном подключении заведения из админки. */
@RestController
@RequestMapping("/api/v1/admin/partner-owners")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Partner owners (Admin)")
public class AdminPartnerOwnerController {

    private final KeycloakTokenService keycloak;

    public AdminPartnerOwnerController(KeycloakTokenService keycloak) {
        this.keycloak = keycloak;
    }

    public record CreateRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Size(max = 100) String firstName,
            @Size(max = 100) String lastName,
            @Size(max = 32) String phone,
            @Size(max = 5) String locale,
            /** Заведение владельца: попадёт в JWT клеймом partner_id. */
            UUID partnerId
    ) {}

    public record CreateResponse(UUID keycloakUserId, String email) {}

    @PostMapping
    @Operation(summary = "Создать доступ владельца заведения")
    public ResponseEntity<CreateResponse> create(@Valid @RequestBody CreateRequest req) {
        String id = keycloak.createPartnerOwner(req.email(), req.password(), req.firstName(),
                req.lastName(), req.phone(), req.locale(),
                req.partnerId() == null ? null : req.partnerId().toString());
        return ResponseEntity.ok(new CreateResponse(UUID.fromString(id), req.email().trim().toLowerCase()));
    }
}
