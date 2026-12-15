package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import kz.foodsave.notificationservice.application.NotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin SMS-рассылка по шаблонам. Аналог push-уведомлений, но через SMS-канал.
 *
 * Шаблоны хранятся в notification_templates (id, locale, channel=SMS).
 * Каждому получателю рендерится с его персональными params.
 */
@RestController
@RequestMapping("/api/v1/admin/sms")
@Tag(name = "SMS Broadcast (Admin)")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
public class SmsBroadcastController {

    private final NotificationService notifications;

    public SmsBroadcastController(NotificationService notifications) {
        this.notifications = notifications;
    }

    public record Recipient(
            UUID userId,
            @NotBlank @Pattern(regexp = "^\\+7\\d{10}$") String phone,
            Map<String, String> params
    ) {}

    public record BroadcastRequest(
            @NotBlank String templateId,
            String locale,
            @NotEmpty List<Recipient> recipients
    ) {}

    public record BroadcastResponse(int sent, int failed, String error) {}

    @Operation(summary = "Broadcast SMS by template to a list of recipients (per-recipient params)")
    @PostMapping("/broadcast")
    public ResponseEntity<BroadcastResponse> broadcast(@Valid @RequestBody BroadcastRequest req) {
        List<NotificationService.SmsRecipient> recipients = req.recipients().stream()
                .map(r -> new NotificationService.SmsRecipient(r.userId(), r.phone(), r.params()))
                .toList();
        NotificationService.BroadcastResult res =
                notifications.broadcastSms(req.templateId(), req.locale(), recipients);
        return ResponseEntity.ok(new BroadcastResponse(res.sent(), res.failed(), res.error()));
    }
}
