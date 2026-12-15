package kz.foodsave.posservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.posservice.application.PosConnectionService;
import kz.foodsave.posservice.application.PosSyncService;
import kz.foodsave.posservice.application.PosterOAuthService;
import org.springframework.data.redis.core.StringRedisTemplate;
import kz.foodsave.posservice.domain.PosCredentials;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/**
 * Подключение кассы силами самого заведения.
 *
 * <p>В отличие от {@link PosCredentialsController}, который остаётся админским,
 * здесь partnerId берётся из JWT: партнёр не может записать credentials
 * чужому заведению, даже подставив другой id в тело запроса.</p>
 */
@RestController
@RequestMapping("/api/v1/partners/me/pos")
@Tag(name = "POS Integration")
// Ключи кассы — уровень владельца заведения. PARTNER_STAFF сюда не пускаем:
// сотруднику на выдаче доступ к credentials не нужен.
@PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
public class PartnerPosController {

    private final PosCredentialsRepository repo;
    private final PosSyncService sync;
    private final PosterOAuthService poster;
    private final StringRedisTemplate redis;
    private final PosConnectionService connections;

    public PartnerPosController(PosCredentialsRepository repo, PosSyncService sync,
                                PosterOAuthService poster, StringRedisTemplate redis,
                                PosConnectionService connections) {
        this.repo = repo;
        this.sync = sync;
        this.poster = poster;
        this.redis = redis;
        this.connections = connections;
    }

    public record CredentialsRequest(@NotBlank String adapterName, @NotBlank String credentialsJson) {}

    /** Секреты наружу не отдаём — только факт подключения и какой адаптер. */
    public record CredentialsView(String adapterName, boolean active, Instant updatedAt, boolean configured) {}

    public record TestResult(boolean ok) {}

    @Operation(summary = "Какие кассы можно подключить")
    @GetMapping("/adapters")
    public ResponseEntity<java.util.List<String>> adapters() {
        return ResponseEntity.ok(sync.adapterNames().stream().sorted().toList());
    }

    @Operation(summary = "Текущее подключение кассы")
    @GetMapping("/credentials")
    public ResponseEntity<CredentialsView> current() {
        return repo.findById(currentPartnerId())
                .filter(c -> !c.isDeleted())
                .map(c -> ResponseEntity.ok(new CredentialsView(c.getAdapterName(), c.isActive(), null, true)))
                .orElseGet(() -> ResponseEntity.ok(new CredentialsView(null, false, null, false)));
    }

    @Operation(summary = "Подключить или обновить кассу заведения")
    @PutMapping("/credentials")
    public ResponseEntity<CredentialsView> upsert(@Valid @RequestBody CredentialsRequest req) {
        PosCredentials credentials =
                connections.upsert(currentPartnerId(), req.adapterName(), req.credentialsJson());
        return ResponseEntity.ok(new CredentialsView(credentials.getAdapterName(), credentials.isActive(), null, true));
    }

    @Operation(summary = "Проверить подключение, ничего не сохраняя")
    @PostMapping("/test-connection")
    public ResponseEntity<TestResult> test(@Valid @RequestBody CredentialsRequest req) {
        return ResponseEntity.ok(new TestResult(
                connections.testConnection(req.adapterName(), req.credentialsJson())));
    }

    @Operation(summary = "Синхронизировать меню из кассы прямо сейчас")
    @PostMapping("/sync")
    public ResponseEntity<PosSyncService.SyncResult> syncNow() {
        return ResponseEntity.ok(sync.syncMenu(currentPartnerId()));
    }

    // ──────────────────────── Poster: установка по OAuth ────────────────────────

    public record PosterAuthUrl(String url) {}

    public record PosterConnectRequest(@NotBlank String account, @NotBlank String code) {}

    public record PosterConnected(String accountName, String accountNumber, String companyName,
                                  PosSyncService.SyncResult sync) {}

    @Operation(summary = "Ссылка на установку приложения FoodSave в аккаунт Poster",
            description = "Шаг 1 OAuth: заведение уходит по этой ссылке и подтверждает доступ. "
                    + "account необязателен — с ним Poster не переспрашивает, в какой аккаунт ставить.")
    @GetMapping("/poster/authorize-url")
    public ResponseEntity<PosterAuthUrl> posterAuthorizeUrl(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String account) {
        return ResponseEntity.ok(new PosterAuthUrl(poster.authorizeUrl(account)));
    }

    @Operation(summary = "Завершить установку Poster",
            description = "Шаг 3 OAuth: меняем одноразовый code на токен заведения, сохраняем "
                    + "его как credentials кассы и сразу тянем меню.")
    @PostMapping("/poster/connect")
    public ResponseEntity<PosterConnected> posterConnect(@Valid @RequestBody PosterConnectRequest req) {
        UUID partnerId = currentPartnerId();
        PosterOAuthService.Installation installed = poster.exchangeCode(req.account(), req.code());

        PosCredentials credentials = repo.findById(partnerId)
                .orElseGet(() -> new PosCredentials(partnerId, "poster", poster.credentialsJson(installed)));
        credentials.update("poster", poster.credentialsJson(installed));
        repo.save(credentials);
        connections.recordEvent(partnerId, "poster", "CONNECTED", installed.accountName());

        // Меню тянем сразу: заведение подключало кассу ради того, чтобы собрать бокс
        // из своих позиций, а не чтобы потом искать кнопку «синхронизировать».
        PosSyncService.SyncResult result = sync.syncMenu(partnerId);
        return ResponseEntity.ok(new PosterConnected(installed.accountName(), installed.accountNumber(),
                installed.companyName(), result));
    }

    public record PosterClaimRequest(@NotBlank String account) {}

    @Operation(summary = "Подтвердить установку Poster после возврата из браузера",
            description = "Код, который Poster отдал на callback, ждёт в Redis 15 минут. "
                    + "Здесь он меняется на токен и привязывается к заведению из JWT.")
    @PostMapping("/poster/claim")
    public ResponseEntity<PosterConnected> posterClaim(@Valid @RequestBody PosterClaimRequest req) {
        String key = PosterCallbackController.PENDING_PREFIX + req.account().trim();
        String code = redis.opsForValue().get(key);
        if (code == null || code.isBlank()) {
            throw new FoodSaveException("POSTER_NO_PENDING_INSTALL",
                    "Установка не найдена или устарела. Подключите кассу заново.");
        }
        ResponseEntity<PosterConnected> connected =
                posterConnect(new PosterConnectRequest(req.account(), code));
        // Код одноразовый: повторно он всё равно не сработает.
        redis.delete(key);
        return connected;
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("NO_PARTNER", "JWT не содержит partner_id"));
    }
}
