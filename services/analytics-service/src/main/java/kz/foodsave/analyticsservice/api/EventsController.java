package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import kz.foodsave.analyticsservice.application.ClientEventService;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Приём клиентских событий приложения для product/funnel/attribution-аналитики. */
@RestController
@RequestMapping("/api/v1/events")
@Tag(name = "Client Events")
public class EventsController {

    private final ClientEventService events;

    public EventsController(ClientEventService events) {
        this.events = events;
    }

    public record BatchRequest(@NotEmpty @jakarta.validation.constraints.Size(max = 50)
                               List<ClientEventService.Incoming> events) {}

    @Operation(summary = "Отправить батч клиентских событий")
    @PostMapping
    public ResponseEntity<Map<String, Integer>> ingest(@Valid @RequestBody BatchRequest req) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        int n = events.ingest(userId, req.events());
        return ResponseEntity.accepted().body(Map.of("accepted", n));
    }
}
