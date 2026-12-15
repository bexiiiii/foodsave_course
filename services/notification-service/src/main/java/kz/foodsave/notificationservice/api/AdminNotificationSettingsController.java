package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.notificationservice.application.NotificationCatalog;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.application.PlatformSettingsService;
import kz.foodsave.notificationservice.domain.DeliveryLog;
import kz.foodsave.notificationservice.domain.UserDevice;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
 * Админка → «Уведомления»: выключатели типов на всю платформу, тестовая
 * отправка с исходом по каждому устройству и журнал доставки.
 */
@RestController
@RequestMapping("/api/v1/admin/notifications")
@Tag(name = "Admin notification settings")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminNotificationSettingsController {

    private final PlatformSettingsService settings;
    private final NotificationService notifications;
    private final NeighbourClients neighbours;

    public AdminNotificationSettingsController(PlatformSettingsService settings, NotificationService notifications,
                                               NeighbourClients neighbours) {
        this.settings = settings;
        this.notifications = notifications;
        this.neighbours = neighbours;
    }

    /** sendTime — «HH:mm» по Алматы, только для подборки в пик (scheduled = true в списке). */
    public record SettingChange(@NotBlank String type, Boolean enabled, String sendTime) {}

    @Operation(summary = "Типы уведомлений и их выключатели (по умолчанию всё включено)")
    @GetMapping("/settings")
    public List<PlatformSettingsService.Row> list() {
        return settings.list();
    }

    @Operation(summary = "Включить/выключить типы уведомлений",
            description = "Тело: [{type, enabled, sendTime}]. sendTime — «HH:mm» по Алматы, только у типов "
                    + "с scheduled = true (подборка в пик), с 09:00 до 20:30. Ответ — полный список.")
    @PutMapping("/settings")
    public List<PlatformSettingsService.Row> update(@RequestBody List<@Valid SettingChange> changes) {
        Map<String, Boolean> m = new LinkedHashMap<>();
        Map<String, String> times = new LinkedHashMap<>();
        for (SettingChange c : changes) {
            if (NotificationCatalog.ofType(c.type()).isEmpty()) {
                throw new FoodSaveException("BAD_REQUEST", "Неизвестный тип уведомления: " + c.type());
            }
            if (c.enabled() != null) m.put(c.type(), c.enabled());
            if (c.sendTime() != null && !c.sendTime().isBlank()) times.put(c.type(), sendTime(c.type(), c.sendTime()));
        }
        UUID by = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        return settings.update(m, times, by);
    }

    /** «HH:mm» в разрешённом диапазоне — иначе подборку съели бы тихие часы маркетинга. */
    static String sendTime(String type, String raw) {
        if (kz.foodsave.notificationservice.peak.PeakWindow.ofType(type).isEmpty()) {
            throw new FoodSaveException("BAD_REQUEST", "У типа " + type + " нет времени отправки");
        }
        java.time.LocalTime t;
        try {
            t = java.time.LocalTime.parse(raw.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new FoodSaveException("BAD_REQUEST", "Время в формате ЧЧ:ММ, например 11:30");
        }
        if (t.isBefore(PlatformSettingsService.SEND_TIME_MIN) || t.isAfter(PlatformSettingsService.SEND_TIME_MAX)) {
            throw new FoodSaveException("BAD_REQUEST", "Время подборки — с 09:00 до 20:30: с 21:00 до 09:00 реклама не уходит");
        }
        return t.withSecond(0).withNano(0).toString();
    }

    public record DeviceRow(UUID id, UUID userId, String platform, String appContext, boolean active,
                            String tokenTail, Instant createdAt, Instant updatedAt) {
        static DeviceRow of(UserDevice d) {
            String t = d.getFcmToken();
            String tail = t == null ? null : t.length() <= 8 ? t : "…" + t.substring(t.length() - 8);
            return new DeviceRow(d.getId(), d.getUserId(), d.getPlatform(), d.getAppContext(), d.isActive(),
                    tail, d.getCreatedAt(), d.getUpdatedAt());
        }
    }

    @Operation(summary = "Устройства пользователя (все приложения, включая отключённые)")
    @GetMapping("/devices")
    public List<DeviceRow> devices(@RequestParam UUID userId) {
        return notifications.devicesOf(userId).stream().map(DeviceRow::of).toList();
    }

    /** Получатель теста: человек, у которого есть устройство в нужном приложении. */
    public record Recipient(UUID userId, String name, String email, String phone, int devices,
                            List<String> platforms, Instant lastSeen) {}

    @Operation(summary = "Кому можно отправить тест: люди с устройствами в приложении",
            description = "appContext=ADMIN — администраторы, у которых открыта админка на телефоне "
                    + "(устройство ADMIN регистрирует только аккаунт с ролью ADMIN/SUPER_ADMIN). "
                    + "appContext=PARTNER_PRO + partnerId — владелец и сотрудники заведения с "
                    + "FoodSave Partner. q — поиск по имени, почте, телефону.")
    @GetMapping("/recipients")
    public List<Recipient> recipients(@RequestParam String appContext,
                                      @RequestParam(required = false) UUID partnerId,
                                      @RequestParam(required = false) String q) {
        String ctx = appContext.trim().toUpperCase();
        List<UserDevice> found = new java.util.ArrayList<>();
        switch (ctx) {
            case "ADMIN" -> found.addAll(notifications.activeDevices("ADMIN"));
            case "PARTNER_PRO" -> {
                if (partnerId == null) throw new FoodSaveException("BAD_REQUEST", "Укажите заведение");
                for (UUID m : neighbours.partnerMembers(partnerId.toString())) {
                    found.addAll(notifications.activeDevices(m, "PARTNER_PRO"));
                }
            }
            default -> throw new FoodSaveException("BAD_REQUEST", "appContext: ADMIN или PARTNER_PRO");
        }
        // Один телефон может числиться за человеком несколько раз — считаем по токену.
        Map<UUID, Map<String, UserDevice>> byUser = new LinkedHashMap<>();
        for (UserDevice d : found) {
            byUser.computeIfAbsent(d.getUserId(), k -> new LinkedHashMap<>()).putIfAbsent(d.getFcmToken(), d);
        }
        var contacts = neighbours.contacts(byUser.keySet());
        String needle = q == null ? "" : q.trim().toLowerCase();
        List<Recipient> out = new java.util.ArrayList<>();
        byUser.forEach((userId, devs) -> {
            var c = contacts.get(userId.toString());
            String name = c == null ? null : (c.getFirstName() + " " + c.getLastName()).trim();
            String email = c == null || c.getEmail().isBlank() ? null : c.getEmail();
            String phone = c == null || c.getPhone().isBlank() ? null : c.getPhone();
            if (!needle.isEmpty()) {
                String hay = String.join(" ", name == null ? "" : name, email == null ? "" : email,
                        phone == null ? "" : phone, userId.toString()).toLowerCase();
                if (!hay.contains(needle)) return;
            }
            List<String> platforms = devs.values().stream().map(UserDevice::getPlatform)
                    .filter(java.util.Objects::nonNull).distinct().sorted().toList();
            Instant last = devs.values().stream().map(UserDevice::getUpdatedAt)
                    .filter(java.util.Objects::nonNull).max(Instant::compareTo).orElse(null);
            out.add(new Recipient(userId, name == null || name.isBlank() ? null : name, email, phone,
                    devs.size(), platforms, last));
        });
        out.sort(java.util.Comparator.comparing(Recipient::lastSeen,
                java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
        return out;
    }

    public record TestRequest(UUID userId, UUID partnerId, String appContext,
                              @Size(max = 120) String title, @Size(max = 500) String body) {}

    @Operation(summary = "Тестовое уведомление: входящие + пуш, исход по каждому устройству",
            description = "userId — Keycloak id; partnerId — всем сотрудникам заведения в FoodSave Partner.")
    @PostMapping("/test")
    public NotificationService.TestResult test(@Valid @RequestBody TestRequest req) {
        if ((req.userId() == null) == (req.partnerId() == null)) {
            throw new FoodSaveException("BAD_REQUEST", "Укажите пользователя или заведение");
        }
        if (req.partnerId() != null) {
            List<UUID> members = neighbours.partnerMembers(req.partnerId().toString());
            if (members.isEmpty()) {
                return new NotificationService.TestResult(List.of(), 0, 0, 0,
                        "У заведения нет пользователей (или partner-service не ответил)", List.of());
            }
            return notifications.sendTest(members, "PARTNER_PRO", req.title(), req.body());
        }
        String ctx = req.appContext() == null || req.appContext().isBlank() ? "CUSTOMER" : req.appContext().trim();
        if (!List.of("CUSTOMER", "PARTNER_PRO", "ADMIN").contains(ctx)) {
            throw new FoodSaveException("BAD_REQUEST", "appContext: CUSTOMER, PARTNER_PRO или ADMIN");
        }
        return notifications.sendTest(List.of(req.userId()), ctx, req.title(), req.body());
    }

    public record LogRow(UUID id, Instant sentAt, String channel, String templateId, String typeTitle,
                         UUID userId, String status, String error, String target) {
        static LogRow of(DeliveryLog l) {
            String t = l.getTarget();
            String tail = t == null ? null : t.length() <= 8 ? t : "…" + t.substring(t.length() - 8);
            return new LogRow(l.getId(), l.getSentAt(), l.getChannel() == null ? null : l.getChannel().name(),
                    l.getTemplateId(), NotificationCatalog.titleOfTemplate(l.getTemplateId()), l.getUserId(),
                    l.getStatus() == null ? null : l.getStatus().name(), l.getErrorMessage(), tail);
        }
    }

    @Operation(summary = "Журнал доставки: последние записи (по умолчанию 100)")
    @GetMapping("/delivery-log")
    public List<LogRow> deliveryLog(@RequestParam(required = false) UUID userId,
                                    @RequestParam(required = false) String status,
                                    @RequestParam(required = false) String templateId,
                                    @RequestParam(defaultValue = "100") int limit) {
        DeliveryLog.Status st = null;
        if (status != null && !status.isBlank()) {
            try {
                st = DeliveryLog.Status.valueOf(status.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new FoodSaveException("BAD_REQUEST", "status: SENT, FAILED или SKIPPED");
            }
        }
        String tpl = templateId == null || templateId.isBlank() ? null : templateId.trim();
        return notifications.recentDeliveries(userId, st, tpl, limit).stream().map(LogRow::of).toList();
    }
}
