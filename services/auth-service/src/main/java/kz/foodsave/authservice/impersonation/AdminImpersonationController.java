package kz.foodsave.authservice.impersonation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** «Войти как партнёр (только просмотр)»: выдача короткого токена владельца и журнал входов. */
@RestController
@RequestMapping("/api/v1/admin/impersonation")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Impersonation (Admin)")
public class AdminImpersonationController {

    private final ImpersonationService service;

    public AdminImpersonationController(ImpersonationService service) {
        this.service = service;
    }

    public record StartRequest(
            @NotNull UUID partnerId,
            /** Зачем админ входит в кабинет — попадает в журнал. */
            @NotBlank @Size(min = 3, max = 500) String reason
    ) {}

    @PostMapping
    @Operation(summary = "Войти как владелец заведения: токен только для чтения на 15 минут")
    public ResponseEntity<ImpersonationService.Grant> start(@Valid @RequestBody StartRequest req,
                                                            HttpServletRequest http) {
        Jwt jwt = SecurityUtils.currentJwt()
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        String email = jwt.getClaimAsString("email");
        if (email == null) email = jwt.getClaimAsString("preferred_username");
        ImpersonationService.Grant grant = service.start(jwt.getSubject(), email, req.partnerId(),
                req.reason(), clientIp(http));
        // Токен не должен оседать в кэшах прокси и браузера.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(grant);
    }

    @GetMapping("/log")
    @Operation(summary = "Журнал входов от имени партнёра (новые сверху)")
    public List<ImpersonationService.LogEntry> log(@RequestParam(required = false) UUID partnerId,
                                                   @RequestParam(defaultValue = "50") int limit) {
        return service.log(partnerId, limit);
    }

    /** Первый адрес из X-Forwarded-For (его ставят nginx и шлюз), иначе адрес соединения. */
    private static String clientIp(HttpServletRequest http) {
        String xff = http.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        return http.getRemoteAddr();
    }
}
