package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.domain.InAppNotification;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Сообщение одному покупателю из админки и отметки прочтения.
 *
 * <p>В выпущенном приложении покупатель видит наши сообщения в «Уведомлениях»
 * (входящие) и пушем. Приложение само отмечает строку прочитанной при
 * нажатии, поэтому {@code readAt} — честная отметка «прочитано».</p>
 */
@RestController
@RequestMapping("/api/v1/admin/notifications")
@Tag(name = "Admin user notifications")
// Личная переписка и входящие покупателя — только поддержке и админам;
// маркетинг работает через рассылки.
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminUserNotificationController {

    private final NotificationService notifications;
    private final NeighbourClients neighbours;

    public AdminUserNotificationController(NotificationService notifications, NeighbourClients neighbours) {
        this.notifications = notifications;
        this.neighbours = neighbours;
    }

    public record SendToUserRequest(
            @NotNull UUID userId,
            @NotBlank @Size(max = 255) String title,
            @NotBlank @Size(max = 4000) String body,
            @Size(max = 255) String deepLink) {}

    public record ReadStatus(Instant createdAt, Instant readAt) {}

    public record InboxRow(UUID id, String templateId, String title, String body, String deepLink,
                           Instant createdAt, Instant readAt) {
        static InboxRow of(InAppNotification n) {
            return new InboxRow(n.getId(), n.getTemplateId(), n.getTitle(), n.getBody(), n.getDeepLink(),
                    n.getCreatedAt(), n.getReadAt());
        }
    }

    @Operation(summary = "Написать одному покупателю: входящие + пуш",
            description = "userId — Keycloak id. Во входящие пишется всегда; пуш — если у покупателя "
                    + "включены пуши и есть устройство. Нажатие на пуш открывает deepLink или «Уведомления».")
    @PostMapping("/user")
    public NotificationService.DirectResult sendToUser(@Valid @RequestBody SendToUserRequest req) {
        String link = req.deepLink() == null || req.deepLink().isBlank() ? null : req.deepLink().trim();
        // Только ссылки внутрь приложения: пуш «от FoodSave» на внешний сайт —
        // готовый фишинг, если доступ админа попадёт не в те руки.
        if (link != null && !(link.startsWith("foodsave://") || (link.startsWith("/") && !link.startsWith("//")))) {
            throw new kz.foodsave.shared.domain.exception.FoodSaveException("BAD_REQUEST",
                    "Ссылка должна вести внутрь приложения");
        }
        return notifications.sendDirect(null, req.userId(), "SUPPORT_MESSAGE", req.title().trim(),
                req.body().trim(), link, link == null ? "/notifications" : link,
                neighbours.transactionalPushAllowed(req.userId()));
    }

    @Operation(summary = "Прочитано ли: по id строк входящих",
            description = "Ответ: {id: {createdAt, readAt}}. Нет id в ответе — строки во входящих нет. "
                    + "Для ответов поддержки id строки = id сообщения тикета.")
    @GetMapping("/read-status")
    public Map<UUID, ReadStatus> readStatus(@RequestParam List<UUID> ids) {
        Map<UUID, ReadStatus> out = new LinkedHashMap<>();
        if (ids.size() > 500) ids = ids.subList(0, 500);
        for (InAppNotification n : notifications.byIds(ids)) {
            out.put(n.getId(), new ReadStatus(n.getCreatedAt(), n.getReadAt()));
        }
        return out;
    }

    @Operation(summary = "Входящие покупателя глазами админа (с отметками прочтения)")
    @GetMapping("/user/{userId}")
    public Page<InboxRow> userInbox(@PathVariable UUID userId,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return notifications.inbox(userId, "CUSTOMER",
                        PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)))
                .map(InboxRow::of);
    }
}
