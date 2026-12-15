package kz.foodsave.notificationservice.application;

import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * События, которые должна увидеть команда платформы.
 *
 * <p>Каждое — строка во «Входящих» админки (её пишет analytics-service по
 * событию {@code admin.inbox.item}, статус OPEN — отсюда бейдж) и пуш на
 * телефоны, где открыта админка (app_context ADMIN). Выключатель типа в
 * админке («Уведомления» → «Команде») глушит и то, и другое.</p>
 */
@Service
public class AdminNotifier {

    private static final Logger log = LoggerFactory.getLogger(AdminNotifier.class);

    public enum Severity { INFO, WARNING, CRITICAL }

    /**
     * @param type        тип из каталога (ADMIN_*) — выключатель и журнал доставки
     * @param inboxEvent  event_type строки во входящих: по нему админка считает
     *                    счётчики (PARTNER_PENDING_MODERATION, PAYOUT_REQUESTED, DISPUTE_OPEN, …)
     * @param dedupKey    не null — одинаковые события за {@code dedupFor} схлопываются в одно
     */
    public record Alert(String type, String inboxEvent, Severity severity, String resourceType, String resourceId,
                        String title, String body, String deepLink, String dedupKey, Duration dedupFor,
                        Map<String, String> metadata) {
        public static Alert of(String type, String inboxEvent, Severity severity, String resourceType,
                               String resourceId, String title, String body) {
            return new Alert(type, inboxEvent, severity, resourceType, resourceId, title, body, null, null, null, null);
        }
        public Alert dedup(String key, Duration window) {
            return new Alert(type, inboxEvent, severity, resourceType, resourceId, title, body, deepLink, key, window, metadata);
        }
        public Alert meta(Map<String, String> m) {
            return new Alert(type, inboxEvent, severity, resourceType, resourceId, title, body, deepLink, dedupKey, dedupFor, m);
        }
    }

    private final NotificationService notifications;
    private final PlatformSettingsService settings;
    private final EventPublisher events;
    private final StringRedisTemplate redis;
    private final kz.foodsave.notificationservice.sender.EmailSender email;

    /** Кому слать письма о ключевых событиях; пусто — письма не уходят. */
    private java.util.List<String> alertEmails = java.util.List.of();
    /** Типы событий, о которых пишем на почту. Регистрации покупателей и ответы в тикетах сюда не входят: их много. */
    private java.util.Set<String> emailTypes = java.util.Set.of();
    private String adminWebUrl = "";

    @org.springframework.beans.factory.annotation.Autowired
    public AdminNotifier(NotificationService notifications, PlatformSettingsService settings,
                         EventPublisher events, StringRedisTemplate redis,
                         kz.foodsave.notificationservice.sender.EmailSender email,
                         @org.springframework.beans.factory.annotation.Value("${foodsave.admin-alerts.emails:}") String alertEmails,
                         @org.springframework.beans.factory.annotation.Value("${foodsave.admin-alerts.email-types:ADMIN_PARTNER_APPLICATION,ADMIN_PARTNER_REGISTERED,ADMIN_REFUND_REQUESTED,ADMIN_DISPUTE_OPENED,ADMIN_TICKET_CREATED,ADMIN_ORDER_CANCELLED_BY_PARTNER,ADMIN_PAYOUT_REQUESTED,ADMIN_FRAUD_SIGNAL,ADMIN_POS_SYNC_FAILED,ADMIN_LOW_RATING,ADMIN_REVIEW_REPORTED}") String emailTypes,
                         @org.springframework.beans.factory.annotation.Value("${foodsave.admin-alerts.admin-web-url:}") String adminWebUrl) {
        this(notifications, settings, events, redis, email);
        this.alertEmails = split(alertEmails);
        this.emailTypes = java.util.Set.copyOf(split(emailTypes));
        this.adminWebUrl = adminWebUrl == null ? "" : adminWebUrl.trim().replaceAll("/+$", "");
    }

    /** Без писем — для тестов и прежних вызовов. */
    public AdminNotifier(NotificationService notifications, PlatformSettingsService settings,
                         EventPublisher events, StringRedisTemplate redis) {
        this(notifications, settings, events, redis, null);
    }

    private AdminNotifier(NotificationService notifications, PlatformSettingsService settings,
                          EventPublisher events, StringRedisTemplate redis,
                          kz.foodsave.notificationservice.sender.EmailSender email) {
        this.notifications = notifications;
        this.settings = settings;
        this.events = events;
        this.redis = redis;
        this.email = email;
    }

    private static java.util.List<String> split(String csv) {
        if (csv == null || csv.isBlank()) return java.util.List.of();
        return java.util.Arrays.stream(csv.split("[,;\\s]+")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static String esc(String v) {
        return v == null ? "" : v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Письмо команде о ключевом событии. Не дошло — событие всё равно есть во входящих и в пуше. */
    private void emailTeam(Alert a) {
        if (email == null || alertEmails.isEmpty() || !emailTypes.contains(a.type())) return;
        String link = adminWebUrl.isEmpty() ? "" :
                "<p><a href=\"" + esc(adminWebUrl) + "\">Открыть админку</a></p>";
        String html = "<h3 style=\"margin:0 0 8px\">" + esc(a.title()) + "</h3>"
                + "<p style=\"margin:0 0 12px;white-space:pre-line\">" + esc(a.body()) + "</p>" + link
                + "<p style=\"color:#888;font-size:12px\">Автоматическое уведомление FoodSave. Отключается в админке: Настройки → Уведомления → Команде.</p>";
        for (String to : alertEmails) {
            try {
                email.send(to, "FoodSave: " + a.title(), html);
            } catch (Exception e) {
                log.warn("admin alert email {} failed: {}", a.type(), e.getMessage());
            }
        }
    }

    /**
     * Экран админки, который открывает нажатие на пуш (путь роутера приложения).
     * Есть id объекта — его карточка, нет — раздел со списком.
     */
    public static String routeOf(String type, String resourceId) {
        boolean id = resourceId != null && resourceId.matches("[0-9a-fA-F-]{36}");
        if (type == null) return "/admin/inbox";
        return switch (type) {
            case "ADMIN_PARTNER_REGISTERED", "ADMIN_POS_SYNC_FAILED" ->
                    id ? "/admin/partner/" + resourceId : "/admin/moderation";
            case "ADMIN_PARTNER_APPLICATION" -> "/admin/partner-applications";
            case "ADMIN_CUSTOMER_REGISTERED" -> "/admin/users";
            case "ADMIN_REFUND_REQUESTED" -> "/admin/refunds";
            case "ADMIN_TICKET_CREATED", "ADMIN_TICKET_REPLY", "ADMIN_DISPUTE_OPENED" ->
                    id ? "/admin/ticket/" + resourceId : "/admin/tickets";
            case "ADMIN_ORDER_CANCELLED_BY_PARTNER" -> id ? "/admin/order/" + resourceId : "/admin/orders";
            case "ADMIN_PAYOUT_REQUESTED" -> "/admin/finance";
            case "ADMIN_FRAUD_SIGNAL" -> "/admin/ops";
            case "ADMIN_LOW_RATING", "ADMIN_REVIEW_REPORTED" -> "/admin/reviews";
            default -> "/admin/inbox";
        };
    }

    public void raise(Alert a) {
        if (!settings.typeEnabled(a.type())) {
            log.info("admin alert {} suppressed by platform settings", a.type());
            return;
        }
        if (a.dedupKey() != null) {
            Boolean first = redis.opsForValue().setIfAbsent("notify:admin:" + a.type() + ":" + a.dedupKey(), "1",
                    a.dedupFor() == null ? Duration.ofHours(1) : a.dedupFor());
            if (!Boolean.TRUE.equals(first)) return;
        }
        Map<String, Object> payload = new HashMap<>();
        payload.put("eventType", a.inboxEvent());
        payload.put("type", a.type());
        payload.put("severity", a.severity().name());
        payload.put("resourceType", a.resourceType());
        payload.put("resourceId", a.resourceId());
        payload.put("title", a.title());
        payload.put("body", a.body());
        String route = a.deepLink() != null ? a.deepLink() : routeOf(a.type(), a.resourceId());
        Map<String, String> meta = new HashMap<>(a.metadata() == null ? Map.of() : a.metadata());
        meta.put("deepLink", route);
        payload.put("metadata", meta);
        try {
            events.publish(RabbitExchanges.ADMIN_EVENTS, RabbitExchanges.Routing.ADMIN_INBOX_ITEM, payload,
                    "ADMIN_INBOX_ITEM");
        } catch (Exception e) {
            log.warn("admin inbox publish {} failed: {}", a.type(), e.getMessage());
        }
        try {
            notifications.alertAdmins(a.type(), a.title(), a.body(), route);
        } catch (Exception e) {
            log.warn("admin push {} failed: {}", a.type(), e.getMessage());
        }
        emailTeam(a);
    }
}
