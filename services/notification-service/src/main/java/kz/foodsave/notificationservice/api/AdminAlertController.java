package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.notificationservice.application.NotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Оповещения команде платформы.
 *
 * <p>Часть работы админа нельзя ждать у экрана: заявка заведения, спорный
 * возврат или сбой кассы должны догнать дежурного push-уведомлением. Здесь —
 * ручная отправка такого оповещения; автоматические шлёт сама платформа.</p>
 */
@RestController
@RequestMapping("/api/v1/admin/notifications")
@Tag(name = "Admin alerts")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminAlertController {

    private final NotificationService notifications;

    public AdminAlertController(NotificationService notifications) {
        this.notifications = notifications;
    }

    public record AlertRequest(
            @NotBlank @Size(max = 120) String title,
            @NotBlank @Size(max = 500) String body) {}

    public record AlertResult(int sent, int failed) {}

    @Operation(summary = "Отправить оповещение всем, у кого открыта админка")
    @PostMapping("/alert")
    public ResponseEntity<AlertResult> alert(@Valid @RequestBody AlertRequest req) {
        NotificationService.BulkResult r = notifications.alertAdmins(req.title(), req.body());
        return ResponseEntity.ok(new AlertResult(r.sent(), r.failed()));
    }
}
