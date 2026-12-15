package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import kz.foodsave.partnerservice.api.dto.PartnerApplicationDtos;
import kz.foodsave.partnerservice.application.PartnerApplicationService;
import kz.foodsave.shared.domain.web.ApiError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Публичная форма «Подключить заведение» — без входа, из приложения FoodSave Partner. */
@RestController
@RequestMapping("/api/v1/partners/applications")
@Tag(name = "Partner applications")
public class PartnerApplicationController {

    private static final Logger log = LoggerFactory.getLogger(PartnerApplicationController.class);

    private final PartnerApplicationService applications;

    public PartnerApplicationController(PartnerApplicationService applications) {
        this.applications = applications;
    }

    @Operation(summary = "Подать заявку на подключение заведения",
            description = "Без авторизации. Не больше 5 заявок в час с одного IP. Аккаунт владельца "
                    + "создаётся выключенным и включается, когда администратор примет заявку.")
    @PostMapping
    public ResponseEntity<?> submit(@Valid @RequestBody PartnerApplicationDtos.SubmitRequest req,
                                    HttpServletRequest http) {
        String ip = clientIp(http);
        if (!applications.tryAcquire(ip)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(ApiError.of("TOO_MANY_REQUESTS",
                    "Слишком много заявок. Попробуйте через час.", 429, http.getRequestURI()));
        }
        if (req.website() != null && !req.website().isBlank()) {
            // Бот заполнил скрытое поле: отвечаем как обычно, ничего не сохраняя.
            log.info("partner application honeypot triggered from {}", ip);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(new PartnerApplicationDtos.SubmitResponse(UUID.randomUUID(), "NEW"));
        }
        var saved = applications.submit(req, ip);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new PartnerApplicationDtos.SubmitResponse(saved.getId(), saved.getStatus()));
    }

    /**
     * IP для лимита заявок. X-Real-IP выставляет наш nginx из $remote_addr и
     * перезаписывает то, что прислал клиент, поэтому его нельзя подделать.
     * X-Forwarded-For клиент дописывает сам — из него берём только правый адрес,
     * который добавил доверенный прокси.
     */
    static String clientIp(HttpServletRequest http) {
        String real = http.getHeader("X-Real-IP");
        if (real != null && !real.isBlank()) return real.trim();
        String xff = http.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] hops = xff.split(",");
            return hops[hops.length - 1].trim();
        }
        return http.getRemoteAddr();
    }
}
