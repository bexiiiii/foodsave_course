package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.notificationservice.application.PushTemplateService;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Админка → «Настройки → Тексты пушей»: тексты транзакционных уведомлений
 * по языкам. Правка действует на следующую отправку.
 */
@RestController
@RequestMapping("/api/v1/admin/notifications/templates")
@Tag(name = "Admin notification templates")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminPushTemplateController {

    private final PushTemplateService templates;

    public AdminPushTemplateController(PushTemplateService templates) {
        this.templates = templates;
    }

    public record TextRequest(String title, String body) {}

    @Operation(summary = "Шаблоны канала с текстами ru/kz/en, переменными и системным текстом",
            description = "channel: PUSH (по умолчанию), SMS, EMAIL.")
    @GetMapping
    public List<PushTemplateService.TemplateView> list(@RequestParam(defaultValue = "PUSH") String channel) {
        return templates.list(channel);
    }

    @Operation(summary = "Один шаблон со всеми языками")
    @GetMapping("/{templateId}")
    public PushTemplateService.TemplateView get(@PathVariable String templateId,
                                                @RequestParam(defaultValue = "PUSH") String channel) {
        return templates.get(templateId, channel);
    }

    @Operation(summary = "Изменить текст на языке",
            description = "Тело: {title, body}. 400 — пустой текст, неизвестная переменная, непарная скобка "
                    + "или убрана обязательная переменная. Нет строки языка — создаётся.")
    @PutMapping("/{templateId}/{locale}")
    public PushTemplateService.TemplateView update(@PathVariable String templateId, @PathVariable String locale,
                                                   @RequestParam(defaultValue = "PUSH") String channel,
                                                   @RequestBody TextRequest req) {
        return templates.update(templateId, locale, channel, req.title(), req.body(), actorId(), actorName());
    }

    @Operation(summary = "Вернуть системный текст на языке")
    @PostMapping("/{templateId}/{locale}/reset")
    public PushTemplateService.TemplateView reset(@PathVariable String templateId, @PathVariable String locale,
                                                  @RequestParam(defaultValue = "PUSH") String channel) {
        return templates.reset(templateId, locale, channel, actorId(), actorName());
    }

    private static UUID actorId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
    }

    private static String actorName() {
        return SecurityUtils.currentJwt().map(AdminPushTemplateController::nameOf).orElse(null);
    }

    private static String nameOf(Jwt jwt) {
        String name = jwt.getClaimAsString("name");
        if (name != null && !name.isBlank()) return name;
        String email = jwt.getClaimAsString("email");
        if (email != null && !email.isBlank()) return email;
        return jwt.getClaimAsString("preferred_username");
    }
}
