package kz.foodsave.posservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.posservice.application.PosConnectionService;
import kz.foodsave.posservice.application.PosConnectionService.LastSync;
import kz.foodsave.posservice.application.PosSyncService;
import kz.foodsave.posservice.domain.PosCredentials;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Касса заведения из админки: то же, что партнёр делает в кабинете
 * ({@link PartnerPosController}), но partnerId приходит в пути.
 * Секреты наружу не отдаются — только замаскированные «****1234».
 */
@RestController
@RequestMapping("/api/v1/admin/partners/{partnerId}/pos")
@Tag(name = "POS Integration (admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminPartnerPosController {

    private final PosConnectionService connections;
    private final PosSyncService sync;

    public AdminPartnerPosController(PosConnectionService connections, PosSyncService sync) {
        this.connections = connections;
        this.sync = sync;
    }

    public record ConnectRequest(@NotBlank String adapterName, @NotBlank String credentialsJson) {}

    /** Тело необязательно: без него проверяется сохранённое подключение. */
    public record TestRequest(String adapterName, String credentialsJson) {}

    public record TestResult(boolean ok) {}

    /**
     * Касса глазами админки. {@code lastSync} — последний запуск, {@code history} — до 20 последних.
     * {@code deleted*} — заполнены, если кассу отключили (строка остаётся, ключи стёрты).
     */
    public record AdminPosView(boolean configured, String adapterName, boolean active,
                               Instant updatedAt, Map<String, String> fields, LastSync lastSync,
                               int syncIntervalMinutes, Instant nextSyncAt, Instant lastSuccessAt,
                               String lastError, Instant lastErrorAt, int consecutiveFailures,
                               List<LastSync> history,
                               Instant deletedAt, String deletedBy, String deleteReason) {}

    public record ScheduleRequest(@jakarta.validation.constraints.Min(5) @jakarta.validation.constraints.Max(1440) int intervalMinutes) {}

    @Operation(summary = "Касса заведения: тип, статус, последняя синхронизация (без секретов)")
    @GetMapping
    public ResponseEntity<AdminPosView> current(@PathVariable UUID partnerId) {
        return ResponseEntity.ok(view(partnerId));
    }

    @Operation(summary = "Какие кассы можно подключить")
    @GetMapping("/adapters")
    public ResponseEntity<List<String>> adapters(@PathVariable UUID partnerId) {
        return ResponseEntity.ok(sync.adapterNames());
    }

    @Operation(summary = "Подключить или изменить кассу заведения",
            description = "При правке той же кассы пустые поля сохраняют прежние значения.")
    @PutMapping
    public ResponseEntity<AdminPosView> upsert(@PathVariable UUID partnerId,
                                               @Valid @RequestBody ConnectRequest req) {
        connections.requireKnownAdapter(req.adapterName());
        String json = connections.mergeWithStored(partnerId, req.adapterName(), req.credentialsJson());
        connections.upsert(partnerId, req.adapterName().toLowerCase(), json);
        return ResponseEntity.ok(view(partnerId));
    }

    @Operation(summary = "Проверить связь с кассой, ничего не сохраняя")
    @PostMapping("/test")
    public ResponseEntity<TestResult> test(@PathVariable UUID partnerId,
                                           @RequestBody(required = false) TestRequest req) {
        if (req == null || req.adapterName() == null || req.adapterName().isBlank()) {
            return ResponseEntity.ok(new TestResult(connections.testStored(partnerId)));
        }
        connections.requireKnownAdapter(req.adapterName());
        String json = connections.mergeWithStored(partnerId, req.adapterName(), req.credentialsJson());
        return ResponseEntity.ok(new TestResult(connections.testConnection(req.adapterName(), json)));
    }

    @Operation(summary = "Обновить меню из кассы прямо сейчас")
    @PostMapping("/sync-menu")
    public ResponseEntity<PosSyncService.SyncResult> syncMenu(@PathVariable UUID partnerId) {
        return ResponseEntity.ok(sync.syncMenu(partnerId));
    }

    @Operation(summary = "Как часто тянуть меню из кассы, минут (5–1440)")
    @PutMapping("/schedule")
    public ResponseEntity<AdminPosView> schedule(@PathVariable UUID partnerId,
                                                 @Valid @RequestBody ScheduleRequest req) {
        connections.setSyncInterval(partnerId, req.intervalMinutes());
        return ResponseEntity.ok(view(partnerId));
    }

    @Operation(summary = "Отключить кассу (мягко): ключи стираются, строка остаётся с причиной")
    @DeleteMapping
    public ResponseEntity<Void> disconnect(@PathVariable UUID partnerId,
                                           @org.springframework.web.bind.annotation.RequestParam(required = false)
                                           @jakarta.validation.constraints.Size(max = 500) String reason) {
        connections.disconnect(partnerId, reason);
        return ResponseEntity.noContent().build();
    }

    private AdminPosView view(UUID partnerId) {
        List<kz.foodsave.posservice.domain.SyncRun> runs = connections.history(partnerId);
        List<LastSync> history = runs.stream().map(LastSync::from).toList();
        LastSync last = runs.stream().filter(r -> !r.isConnectionEvent()).findFirst().map(LastSync::from).orElse(null);
        return connections.findIncludingDeleted(partnerId)
                .map(c -> c.isDeleted() ? deleted(c, last, history) : configured(c, last, history))
                .orElseGet(() -> new AdminPosView(false, null, false, null, Map.of(), last,
                        0, null, null, null, null, 0, history, null, null, null));
    }

    private AdminPosView configured(PosCredentials c, LastSync last, List<LastSync> history) {
        return new AdminPosView(true, c.getAdapterName(), c.isActive(), c.getUpdatedAt(),
                connections.maskedFields(c), last,
                c.getSyncIntervalMinutes(), c.getNextSyncAt(), c.getLastSuccessAt(),
                c.getLastError(), c.getLastErrorAt(), c.getConsecutiveFailures(), history,
                null, null, null);
    }

    private AdminPosView deleted(PosCredentials c, LastSync last, List<LastSync> history) {
        return new AdminPosView(false, c.getAdapterName(), false, c.getUpdatedAt(), Map.of(), last,
                c.getSyncIntervalMinutes(), null, c.getLastSuccessAt(), c.getLastError(), c.getLastErrorAt(),
                c.getConsecutiveFailures(), history, c.deletion().getDeletedAt(), c.deletion().getDeletedByName(),
                c.deletion().getDeleteReason());
    }
}
