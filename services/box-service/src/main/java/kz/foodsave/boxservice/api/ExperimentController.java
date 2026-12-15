package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.boxservice.application.ExperimentService;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** A/B-тесты: приложение читает режимы без входа, админка их меняет. */
@RestController
@Tag(name = "App experiments")
public class ExperimentController {

    private final ExperimentService experiments;

    public ExperimentController(ExperimentService experiments) {
        this.experiments = experiments;
    }

    public record ModeRequest(@NotBlank String mode) {}

    @Operation(summary = "Режимы A/B-тестов для приложения",
            description = """
                    Публично, без токена. Ответ: {"modes": {"<id теста>": "AUTO|OFF|TEST|ON"}}.
                    AUTO — как в Firebase Remote Config, OFF — все видят обычный вариант,
                    TEST — 50/50, ON — новый вариант всем.
                    """)
    @GetMapping("/api/v1/boxes/experiments")
    public ResponseEntity<Map<String, Map<String, String>>> modes() {
        Map<String, String> modes = experiments.list().stream()
                .collect(Collectors.toMap(ExperimentService.Row::id, r -> r.mode().name()));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic())
                .body(Map.of("modes", modes));
    }

    @Operation(summary = "A/B-тесты с описанием вариантов и текущим режимом")
    @GetMapping("/api/v1/admin/boxes/experiments")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public List<ExperimentService.Row> list() {
        return experiments.list();
    }

    @Operation(summary = "Изменить режим теста", description = "Тело: {mode}. Приложение подхватит при следующем запуске.")
    @PutMapping("/api/v1/admin/boxes/experiments/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ExperimentService.Row update(@PathVariable String id, @RequestBody ModeRequest req) {
        UUID by = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        String name = SecurityUtils.currentJwt().map(AdminBoxSettingsController::actorName).orElse(null);
        return experiments.update(id, req.mode(), by, name);
    }
}
