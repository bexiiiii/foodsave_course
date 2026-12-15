package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.domain.InAppNotification;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/me/notifications")
@Tag(name = "Notifications", description = "In-app notification inbox and read status")
@PreAuthorize("isAuthenticated()")
public class InAppNotificationController {

    private final NotificationService notifications;

    public InAppNotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    public record NotificationResponse(UUID id, String templateId, String channel, String title,
                                       String body, Instant createdAt, Instant readAt,
                                       /** Куда вести по нажатию: foodsave://orders/{id}, foodsave://box/{id}. */
                                       String deepLink) {
        static NotificationResponse from(InAppNotification value) {
            return new NotificationResponse(value.getId(), value.getTemplateId(), value.getChannel().name(),
                    value.getTitle(), value.getBody(), value.getCreatedAt(), value.getReadAt(),
                    value.getDeepLink());
        }
    }

    public record InboxResponse(Page<NotificationResponse> notifications, long unreadCount) {}

    @GetMapping
    @Operation(summary = "Unified in-app notification inbox")
    public InboxResponse list(
            /** CUSTOMER — приложение покупателя (по умолчанию), PARTNER_PRO — FoodSave Partner. */
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "CUSTOMER") String context,
            @org.springframework.data.web.PageableDefault(size = 20) Pageable pageable) {
        UUID userId = currentUserId();
        String ctx = "PARTNER_PRO".equalsIgnoreCase(context) ? "PARTNER_PRO" : "CUSTOMER";
        return new InboxResponse(notifications.inbox(userId, ctx, pageable).map(NotificationResponse::from),
                notifications.unreadCount(userId, ctx));
    }

    @PatchMapping("/{id}/read")
    @Operation(summary = "Mark an in-app notification as read")
    public ResponseEntity<NotificationResponse> markRead(@PathVariable UUID id) {
        return ResponseEntity.ok(NotificationResponse.from(notifications.markRead(currentUserId(), id)));
    }

    public record MarkAllReadResponse(int markedCount) {}

    @PatchMapping("/read-all")
    @Operation(summary = "Mark all in-app notifications as read")
    public MarkAllReadResponse markAllRead(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "CUSTOMER") String context) {
        String ctx = "PARTNER_PRO".equalsIgnoreCase(context) ? "PARTNER_PRO" : "CUSTOMER";
        return new MarkAllReadResponse(notifications.markAllRead(currentUserId(), ctx));
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
    }
}
