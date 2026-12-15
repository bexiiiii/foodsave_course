package kz.foodsave.userservice.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.application.GdprService;
import kz.foodsave.userservice.domain.UserAccount;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * GDPR-like endpoints (KZ ЗРК «О персональных данных»):
 *   - право на доступ — экспорт всех данных пользователя в JSON
 *   - право на удаление — soft delete + 30-day anonymization
 */
@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "GDPR (Data privacy)")
@PreAuthorize("isAuthenticated()")
public class GdprController {

    private final GdprService gdpr;
    private final ObjectMapper mapper;

    public GdprController(GdprService gdpr, ObjectMapper mapper) {
        this.gdpr = gdpr;
        this.mapper = mapper;
    }

    @Operation(summary = "Export all my data (GDPR Art. 15 — right of access)")
    @GetMapping(value = "/data-export", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ByteArrayResource> dataExport() throws Exception {
        UUID userId = currentUserId();
        Object export = gdpr.export(userId);
        byte[] json = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(export);
        String filename = "foodsave-data-export-" + LocalDate.now() + ".json";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentLength(json.length)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ByteArrayResource(json));
    }

    @Operation(summary = "Soft-delete my account (GDPR Art. 17 — right to erasure). " +
            "Account anonymized after 30 days; Keycloak session is also revoked.")
    @DeleteMapping
    public ResponseEntity<UserAccount> deleteAccount() {
        UUID userId = currentUserId();
        UserAccount u = gdpr.softDelete(userId);
        return ResponseEntity.ok(u);
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
