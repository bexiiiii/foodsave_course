package kz.foodsave.posservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.posservice.application.PosSyncService;
import kz.foodsave.posservice.domain.PosCredentials;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/pos")
@Tag(name = "POS Integration")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class PosCredentialsController {

    private final PosCredentialsRepository repo;
    private final PosSyncService sync;

    public PosCredentialsController(PosCredentialsRepository repo, PosSyncService sync) {
        this.repo = repo;
        this.sync = sync;
    }

    public record CredentialsRequest(
            @NotNull UUID partnerId,
            @NotBlank String adapterName,
            @NotBlank String credentialsJson) {}

    public record TestRequest(@NotBlank String adapterName, @NotBlank String credentialsJson) {}

    /** Без сырых credentialsJson — это секрет, карточке заведения нужен только статус. */
    public record CredentialsStatus(UUID partnerId, String adapterName, boolean active,
                                    java.time.Instant updatedAt) {
        static CredentialsStatus from(PosCredentials c) {
            return new CredentialsStatus(c.getPartnerId(), c.getAdapterName(), c.isActive(), c.getUpdatedAt());
        }
    }

    @Operation(summary = "Статус подключения кассы заведения (без секретов)")
    @GetMapping("/credentials/{partnerId}")
    public ResponseEntity<CredentialsStatus> status(@PathVariable UUID partnerId) {
        return repo.findById(partnerId)
                .map(c -> ResponseEntity.ok(CredentialsStatus.from(c)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @Operation(summary = "List supported POS adapter names")
    @GetMapping("/adapters")
    public ResponseEntity<List<String>> adapters() {
        return ResponseEntity.ok(sync.adapterNames());
    }

    @Operation(summary = "Upsert POS credentials for a partner")
    @PutMapping("/credentials")
    public ResponseEntity<Void> upsert(@Valid @RequestBody CredentialsRequest req) {
        PosCredentials c = repo.findById(req.partnerId())
                .orElse(new PosCredentials(req.partnerId(), req.adapterName(), req.credentialsJson()));
        c.update(req.adapterName(), req.credentialsJson());
        repo.save(c);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Test POS connection without storing credentials")
    @PostMapping("/test-connection")
    public ResponseEntity<Boolean> test(@Valid @RequestBody TestRequest req) {
        return ResponseEntity.ok(sync.testConnection(req.adapterName(), req.credentialsJson()));
    }
}
