package kz.foodsave.notificationservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.notificationservice.application.AdminNotifier;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.config.RabbitTopology;
import kz.foodsave.notificationservice.domain.Channel;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.box.BoxCreatedEvent;
import kz.foodsave.shared.domain.event.customer.CustomerReactivationTriggerEvent;
import kz.foodsave.shared.domain.event.order.OrderCreatedEvent;
import kz.foodsave.shared.domain.event.order.PickupReminderEvent;
import kz.foodsave.shared.domain.event.order.OrderStatusChangedEvent;
import kz.foodsave.shared.domain.event.partner.PartnerApprovedEvent;
import kz.foodsave.shared.domain.event.payment.PaymentFailedEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * События заказов и боксов → уведомления.
 *
 * <p>Текст собирается из подписей, которые приходят в событии: название
 * бокса, заведение, местное время. Раньше в пуш подставлялись uuid заказа
 * и время в UTC — «Ваш заказ #1229b473-… Самовывоз: 2026-09-11T18:00:00Z».</p>
 */
@Component
public class EventListeners {

    private static final Logger log = LoggerFactory.getLogger(EventListeners.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    /** Одно и то же заведение — не чаще раза в сутки на человека (избранное и подборка в пик). */
    private static final Duration NEARBY_COOLDOWN = Duration.ofHours(24);

    private final NotificationService notifications;
    private final NeighbourClients neighbours;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final kz.foodsave.notificationservice.application.PartnerSettingsService partnerSettings;
    private final kz.foodsave.notificationservice.application.PartnerExposureRestrictions exposureRestrictions;
    private final AdminNotifier admin;
    private final kz.foodsave.notificationservice.triggers.MarketingTriggers triggers;
    private final kz.foodsave.notificationservice.application.SupportTelegramAlert supportTelegram;

    public EventListeners(NotificationService notifications, NeighbourClients neighbours,
                          StringRedisTemplate redis, ObjectMapper mapper,
                          kz.foodsave.notificationservice.application.PartnerSettingsService partnerSettings,
                          kz.foodsave.notificationservice.application.PartnerExposureRestrictions exposureRestrictions,
                          AdminNotifier admin,
                          kz.foodsave.notificationservice.triggers.MarketingTriggers triggers,
                          kz.foodsave.notificationservice.application.SupportTelegramAlert supportTelegram) {
        this.triggers = triggers;
        this.supportTelegram = supportTelegram;
        this.notifications = notifications;
        this.neighbours = neighbours;
        this.redis = redis;
        this.mapper = mapper;
        this.partnerSettings = partnerSettings;
        this.exposureRestrictions = exposureRestrictions;
        this.admin = admin;
    }

    /** order.created публикуется после оплаты — заказ подтверждён и у него есть код. */
    @RabbitListener(queues = RabbitExchanges.Queues.ORDER_CREATED)
    public void onOrderCreated(FoodSaveEvent<Object> envelope) {
        try {
            OrderCreatedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            UUID customer = UUID.fromString(ev.customerId());
            Map<String, String> p = new HashMap<>();
            p.put("orderId", ev.orderId());
            p.put("orderCode", nullToEmpty(ev.orderCode()));
            p.put("boxTitle", orDefault(ev.boxTitle(), "Ваш бокс"));
            p.put("partnerName", orDefault(ev.partnerName(), "заведении"));
            p.put("pickupWhen", pickupWhen(ev.pickupWindowStart(), ev.pickupWindowEnd()));
            notifications.send(Channel.PUSH, customer, "ORDER_CREATED", p, ev.locale(), null,
                    orderLink(ev.orderId()), neighbours.transactionalPushAllowed(customer));
        } catch (Exception e) {
            log.warn("ORDER_CREATED handling failed: {}", e.getMessage());
        }
        // Заведению — «Новый заказ». Отдельный try: сбой здесь не должен
        // отменять уже отправленное покупателю.
        try {
            OrderCreatedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            Map<String, String> p = new HashMap<>();
            p.put("orderNumber", orderNumber(ev.orderId()));
            p.put("boxTitle", orDefault(ev.boxTitle(), "Бокс"));
            p.put("quantity", ev.quantity() == null ? "1" : String.valueOf(ev.quantity()));
            p.put("amount", ev.totalAmount() == null ? ""
                    : ev.totalAmount().setScale(0, RoundingMode.HALF_UP).toPlainString());
            p.put("pickupWhen", pickupWhen(ev.pickupWindowStart(), ev.pickupWindowEnd()));
            notifyPartner(ev.partnerId(), "NEW_ORDER", "PARTNER_NEW_ORDER", p, ev.orderId());
        } catch (Exception e) {
            log.warn("PARTNER_NEW_ORDER handling failed: {}", e.getMessage());
        }
    }

    /**
     * Пуш всем, кто работает в заведении: владельцу и активным сотрудникам,
     * только на устройства FoodSave Partner. Уважает настройки уведомлений
     * заведения (/partners/me/notification-settings).
     */
    private void notifyPartner(String partnerId, String settingEvent, String template,
                               Map<String, String> params, String orderId) {
        notifyPartnerLink(partnerId, settingEvent, template, params,
                orderId == null ? "foodsave-partner://orders" : "foodsave-partner://orders/" + orderId);
    }

    /**
     * Все, кто работает в заведении (владелец + активные сотрудники из
     * partner-service), на устройства FoodSave Partner. Настройки заведения
     * (/partners/me/notification-settings) решают, будет ли пуш; null в
     * {@code settingEvent} — настройка не нужна (одобрение заявки).
     */
    private void notifyPartnerLink(String partnerId, String settingEvent, String template,
                                   Map<String, String> params, String deepLink) {
        if (partnerId == null || partnerId.isBlank()) return;
        UUID partner = UUID.fromString(partnerId);
        boolean pushOn = settingEvent == null || partnerSettings.isEnabled(partner, settingEvent, "PUSH");
        boolean inboxOn = settingEvent == null || partnerSettings.isEnabled(partner, settingEvent, "IN_APP");
        if (!pushOn && !inboxOn) return;
        var members = neighbours.partnerMembers(partnerId);
        if (members.isEmpty()) {
            log.warn("{} partner={}: no members resolved (partner-service unreachable or venue has no users)",
                    template, partnerId);
        }
        for (UUID member : members) {
            notifications.send(Channel.PUSH, member, template, params, null, null, deepLink, pushOn, "PARTNER_PRO");
        }
        log.info("{} partner={} members={} link={}", template, partnerId, members.size(), deepLink);
    }

    private static String orderNumber(String orderId) {
        return orderId == null || orderId.length() < 8 ? "" : orderId.substring(0, 8).toUpperCase();
    }

    @RabbitListener(queues = RabbitExchanges.Queues.ORDER_COMPLETED)
    public void onOrderCompleted(FoodSaveEvent<Object> envelope) {
        try {
            OrderStatusChangedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<OrderStatusChangedEvent>() {});
            UUID customer = UUID.fromString(ev.customerId());
            Map<String, String> p = new HashMap<>();
            p.put("orderId", ev.orderId());
            p.put("boxTitle", orDefault(ev.boxTitle(), "Ваш бокс"));
            p.put("partnerName", orDefault(ev.partnerName(), "заведение"));
            notifications.send(Channel.PUSH, customer, "ORDER_COMPLETED", p, ev.locale(), null,
                    orderLink(ev.orderId()), neighbours.transactionalPushAllowed(customer));
        } catch (Exception e) {
            log.warn("ORDER_COMPLETED handling failed: {}", e.getMessage());
        }
    }

    /** Transactional pickup reminders are stored in the inbox even when push is disabled. */
    @RabbitListener(queues = RabbitTopology.PICKUP_REMINDER_QUEUE)
    public void onPickupReminder(FoodSaveEvent<Object> envelope) {
        try {
            PickupReminderEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            if (ev.type() == null) return;
            if (ev.type() == PickupReminderEvent.Type.PARTNER_PICKUP_SOON) {
                // Заведению — порог из админки, только если заказ ещё не собран.
                if (ev.partnerId() == null || !"CONFIRMED".equals(ev.orderStatus())) return;
                Boolean once = redis.opsForValue().setIfAbsent(
                        "notify:pickup-reminder:" + ev.orderId() + ":PARTNER", "1", Duration.ofHours(12));
                if (!Boolean.TRUE.equals(once)) return;
                Map<String, String> pp = new HashMap<>();
                pp.put("orderNumber", orderNumber(ev.orderId()));
                pp.put("boxTitle", orDefault(ev.boxTitle(), "Бокс"));
                pp.put("pickupWhen", pickupWhen(ev.pickupWindowStart(), ev.pickupWindowEnd()));
                notifyPartner(ev.partnerId(), "PICKUP_SOON", "PARTNER_PICKUP_SOON", pp, ev.orderId());
                return;
            }
            UUID customer = UUID.fromString(ev.customerId());
            String template = switch (ev.type()) {
                case TWO_HOURS_BEFORE_PICKUP -> "PICKUP_REMINDER_2H";
                case FORTY_FIVE_MINUTES_BEFORE_CLOSE -> "PICKUP_REMINDER_45M";
                case PARTNER_PICKUP_SOON -> throw new IllegalStateException("handled above");
            };
            String key = "notify:pickup-reminder:" + ev.orderId() + ":" + ev.type().name();
            Boolean first = redis.opsForValue().setIfAbsent(key, "1", Duration.ofHours(6));
            if (!Boolean.TRUE.equals(first)) return;

            Map<String, String> p = new HashMap<>();
            p.put("boxTitle", orDefault(ev.boxTitle(), "Ваш FoodSave box"));
            p.put("partnerName", orDefault(ev.partnerName(), "заведении"));
            p.put("pickupWhen", pickupWhen(ev.pickupWindowStart(), ev.pickupWindowEnd()));
            notifications.send(Channel.PUSH, customer, template, p, ev.locale(), null,
                    orderLink(ev.orderId()), neighbours.transactionalPushAllowed(customer));
        } catch (Exception e) {
            log.warn("PICKUP_REMINDER handling failed: {}", e.getMessage());
        }
    }

    /**
     * Отмена. Неоплаченный заказ, снятый по таймауту, — отдельный текст:
     * человек ничего не отменял, он просто не заплатил.
     */
    @RabbitListener(queues = RabbitExchanges.Queues.ORDER_CANCELLED)
    public void onOrderCancelled(FoodSaveEvent<Object> envelope) {
        try {
            OrderStatusChangedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<OrderStatusChangedEvent>() {});
            UUID customer = UUID.fromString(ev.customerId());
            Map<String, String> p = new HashMap<>();
            p.put("orderId", ev.orderId());
            p.put("boxTitle", orDefault(ev.boxTitle(), "Бокс"));
            p.put("partnerName", orDefault(ev.partnerName(), "заведении"));
            String template;
            if ("PENDING".equals(ev.previousStatus())) {
                template = "ORDER_EXPIRED";
            } else {
                template = "ORDER_CANCELLED";
                // Причина от заведения — первое, что человек хочет знать; без неё
                // текст просто короче на одну фразу.
                String reason = cancellationReasonText(ev.cancelReason(), ev.locale());
                p.put("reasonText", reason.isEmpty() ? "" : reasonPrefix(ev.locale()) + reason + ". ");
                // Возврат обещаем только там, где деньги действительно списывали:
                // наличный заказ приходит с refunded = false.
                p.put("refundText", Boolean.TRUE.equals(ev.refunded())
                        ? "Деньги вернутся на карту — обычно это занимает от нескольких минут до 3 рабочих дней"
                        : "");
            }
            notifications.send(Channel.PUSH, customer, template, p, ev.locale(), null,
                    orderLink(ev.orderId()), neighbours.transactionalPushAllowed(customer));
        } catch (Exception e) {
            log.warn("ORDER_CANCELLED handling failed: {}", e.getMessage());
        }
        // Заведению — только если отменил покупатель оплаченный заказ. Неоплаченный
        // заведение не видело, а свою отмену заведение и так знает.
        try {
            OrderStatusChangedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<OrderStatusChangedEvent>() {});
            boolean wasPaid = "CONFIRMED".equals(ev.previousStatus()) || "READY".equals(ev.previousStatus());
            if (wasPaid && !"PARTNER".equals(ev.cancelledBy())) {
                Map<String, String> p = new HashMap<>();
                p.put("orderNumber", orderNumber(ev.orderId()));
                p.put("boxTitle", orDefault(ev.boxTitle(), "бокс"));
                p.put("quantity", ev.quantity() == null ? "1" : String.valueOf(ev.quantity()));
                notifyPartner(ev.partnerId(), "ORDER_CANCELLED", "PARTNER_ORDER_CANCELLED", p, ev.orderId());
            }
            if (wasPaid && "PARTNER".equals(ev.cancelledBy())) {
                String reason = cancellationReasonText(ev.cancelReason(), "ru");
                admin.raise(AdminNotifier.Alert.of("ADMIN_ORDER_CANCELLED_BY_PARTNER", "ORDER_CANCELLED_BY_PARTNER",
                        AdminNotifier.Severity.WARNING, "Order", ev.orderId(),
                        "Заведение отменило заказ " + orderNumber(ev.orderId()),
                        "«" + orDefault(ev.partnerName(), "Заведение") + "», " + orDefault(ev.boxTitle(), "бокс")
                                + (reason.isEmpty() ? "" : ". Причина: " + reason)));
            }
        } catch (Exception e) {
            log.warn("PARTNER_ORDER_CANCELLED handling failed: {}", e.getMessage());
        }
    }

    /** Заведение собрало заказ (READY). */
    @RabbitListener(queues = RabbitTopology.ORDER_STATUS_QUEUE)
    public void onOrderStatusChanged(FoodSaveEvent<Object> envelope) {
        try {
            OrderStatusChangedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<OrderStatusChangedEvent>() {});
            if (!"READY".equals(ev.newStatus())) return;
            UUID customer = UUID.fromString(ev.customerId());
            Map<String, String> p = new HashMap<>();
            p.put("orderId", ev.orderId());
            p.put("boxTitle", orDefault(ev.boxTitle(), "Ваш бокс"));
            p.put("partnerName", orDefault(ev.partnerName(), "заведении"));
            p.put("orderCode", "из приложения");
            notifications.send(Channel.PUSH, customer, "ORDER_READY", p, ev.locale(), null,
                    orderLink(ev.orderId()), neighbours.transactionalPushAllowed(customer));
        } catch (Exception e) {
            log.warn("order status handling failed: {}", e.getMessage());
        }
    }

    @RabbitListener(queues = RabbitExchanges.Queues.PAYMENT_FAILED)
    public void onPaymentFailed(FoodSaveEvent<Object> envelope) {
        try {
            PaymentFailedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            // В событии нет покупателя; о снятой брони он узнает из ORDER_EXPIRED.
            log.info("PAYMENT_FAILED received: orderId={} reason={}", ev.orderId(), ev.reason());
        } catch (Exception e) {
            log.warn("PAYMENT_FAILED handling failed: {}", e.getMessage());
        }
    }

    /**
     * Возврат и спор — то, что ждёт человека, а не автоматики. Дежурный должен
     * узнать об этом с телефона и увидеть во «Входящих» админки.
     */
    @RabbitListener(queues = RabbitTopology.ADMIN_REFUND_QUEUE)
    public void onRefundRequested(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            String amount = money(str(p.get("amountCents")), true);
            admin.raise(AdminNotifier.Alert.of("ADMIN_REFUND_REQUESTED", "REFUND_REQUESTED",
                    AdminNotifier.Severity.WARNING, "Refund", str(p.get("refundId")),
                    "Запрос на возврат" + (amount.isEmpty() ? "" : " · " + amount),
                    "Заказ " + orderNumber(str(p.get("orderId"))) + ". Откройте раздел «Возвраты»."));
        } catch (Exception e) {
            log.warn("admin alert for refund failed: {}", e.getMessage());
        }
    }

    @RabbitListener(queues = RabbitTopology.ADMIN_DISPUTE_QUEUE)
    public void onDisputeOpened(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            admin.raise(AdminNotifier.Alert.of("ADMIN_DISPUTE_OPENED", "DISPUTE_OPEN",
                    AdminNotifier.Severity.CRITICAL, "Ticket", str(p.get("ticketId")),
                    "Спор по заказу " + orderNumber(str(p.get("orderId"))),
                    orDefault(str(p.get("reason")), "Покупатель открыл спор") + ". Откройте раздел «Обращения»."));
        } catch (Exception e) {
            log.warn("admin alert for dispute failed: {}", e.getMessage());
        }
    }

    /** Покупатель написал в поддержку. */
    @RabbitListener(queues = RabbitTopology.ADMIN_TICKET_CREATED_QUEUE)
    public void onTicketCreated(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            admin.raise(AdminNotifier.Alert.of("ADMIN_TICKET_CREATED", "TICKET_OPEN",
                    AdminNotifier.Severity.WARNING, "Ticket", str(p.get("ticketId")),
                    "Новое обращение: " + orDefault(str(p.get("subject")), "без темы"),
                    snippet(str(p.get("message")), 160)));
        } catch (Exception e) {
            log.warn("admin alert for ticket failed: {}", e.getMessage());
        }
        // Команде в Telegram — отдельно: выключатель пуша админке его не глушит.
        try {
            Map<String, Object> p = payloadMap(envelope);
            supportTelegram.customerWrote(str(p.get("userId")), str(p.get("message")), str(p.get("subject")));
        } catch (Exception e) {
            log.warn("telegram alert for ticket failed: {}", e.getMessage());
        }
    }

    /** Покупатель ответил в обращении — ждёт поддержку. Один сигнал на обращение за 30 минут. */
    @RabbitListener(queues = RabbitTopology.ADMIN_TICKET_REPLY_QUEUE)
    public void onTicketCustomerReply(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            String ticketId = str(p.get("ticketId"));
            admin.raise(AdminNotifier.Alert.of("ADMIN_TICKET_REPLY", "TICKET_REPLY",
                    AdminNotifier.Severity.INFO, "Ticket", ticketId,
                    "Ответ покупателя: " + orDefault(str(p.get("subject")), "обращение"),
                    snippet(str(p.get("body")), 160))
                    .dedup(ticketId, Duration.ofMinutes(30)));
        } catch (Exception e) {
            log.warn("admin alert for ticket reply failed: {}", e.getMessage());
        }
        // В Telegram уходит каждое сообщение покупателя, без 30-минутной склейки.
        try {
            Map<String, Object> p = payloadMap(envelope);
            supportTelegram.customerWrote(str(p.get("userId")), str(p.get("body")), null);
        } catch (Exception e) {
            log.warn("telegram alert for ticket reply failed: {}", e.getMessage());
        }
    }

    /**
     * Поддержка написала покупателю. В выпущенном приложении нет экрана
     * обращений, поэтому сообщение целиком кладём во входящие («Уведомления»
     * показывают текст полностью) под id сообщения тикета — по нему админка
     * видит «прочитано». Нажатие на пуш открывает входящие; строка во входящих
     * ведёт к заказу, если обращение про заказ.
     */
    @RabbitListener(queues = RabbitTopology.TICKET_SUPPORT_MESSAGE_QUEUE)
    public void onTicketSupportMessage(FoodSaveEvent<Object> envelope) {
        Map<String, Object> p = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
        UUID userId = UUID.fromString(String.valueOf(p.get("userId")));
        UUID messageId = UUID.fromString(String.valueOf(p.get("messageId")));
        String subject = p.get("subject") == null ? "" : String.valueOf(p.get("subject")).trim();
        String body = p.get("body") == null ? "" : String.valueOf(p.get("body"));
        // Пуш открывает переписку с поддержкой в приложении (чат), а не заказ.
        Object ticketId = p.get("ticketId");
        Object orderId = p.get("orderId");
        String inboxLink = ticketId != null ? "foodsave://support/" + ticketId
                : orderId == null ? null : "foodsave://orders/" + orderId;
        NotificationService.DirectResult r = notifications.sendDirect(messageId, userId, "SUPPORT_MESSAGE",
                subject.isEmpty() ? "Поддержка FoodSave" : subject, body, inboxLink, "/notifications",
                neighbours.transactionalPushAllowed(userId));
        log.info("ticket {} support message {} → user {}: pushSent={} note={}",
                p.get("ticketId"), messageId, userId, r.pushSent(), r.note());
    }

    /** Заведение само подало заявку — дежурный должен увидеть её без захода в админку. */
    @RabbitListener(queues = RabbitTopology.ADMIN_PARTNER_PENDING_QUEUE)
    public void onPartnerRegistered(FoodSaveEvent<Object> envelope) {
        try {
            var ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<kz.foodsave.shared.domain.event.partner.PartnerRegisteredEvent>() {});
            admin.raise(AdminNotifier.Alert.of("ADMIN_PARTNER_REGISTERED", "PARTNER_PENDING_MODERATION",
                    AdminNotifier.Severity.WARNING, "Partner", ev.partnerId(),
                    "Заявка заведения: " + orDefault(ev.name(), "без названия"),
                    "Ждёт одобрения. Откройте раздел «Заведения»."));
        } catch (Exception e) {
            log.warn("admin alert for partner registration failed: {}", e.getMessage());
        }
    }

    /** Заявка «Подключить заведение»: менеджеру — проверить и принять в «Заявках заведений». */
    @RabbitListener(queues = RabbitTopology.ADMIN_PARTNER_APPLICATION_QUEUE)
    public void onPartnerApplicationSubmitted(FoodSaveEvent<Object> envelope) {
        try {
            var ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<kz.foodsave.shared.domain.event.partner.PartnerApplicationSubmittedEvent>() {});
            String city = ev.cityName() == null || ev.cityName().isBlank() ? "" : ", " + ev.cityName();
            admin.raise(AdminNotifier.Alert.of("ADMIN_PARTNER_APPLICATION", "PARTNER_APPLICATION",
                    AdminNotifier.Severity.WARNING, "PartnerApplication", ev.applicationId(),
                    "Новая заявка: " + orDefault(ev.name(), "без названия") + city,
                    orDefault(ev.contactName(), "Заявитель") + ". Откройте «Заявки заведений»."));
        } catch (Exception e) {
            log.warn("admin alert for partner application failed: {}", e.getMessage());
        }
    }

    /** Новый покупатель — каждой регистрации свой пуш команде. */
    @RabbitListener(queues = RabbitTopology.ADMIN_CUSTOMER_REGISTERED_QUEUE)
    public void onCustomerRegistered(FoodSaveEvent<Object> envelope) {
        try {
            var ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<kz.foodsave.shared.domain.event.customer.CustomerRegisteredEvent>() {});
            String who = orDefault(ev.firstName(), "без имени");
            String body = ev.phone() == null || ev.phone().isBlank()
                    ? "FoodSave ID " + orDefault(ev.foodsaveId(), "—")
                    : ev.phone() + " · FoodSave ID " + orDefault(ev.foodsaveId(), "—");
            admin.raise(AdminNotifier.Alert.of("ADMIN_CUSTOMER_REGISTERED", "CUSTOMER_REGISTERED",
                    AdminNotifier.Severity.INFO, "User", ev.customerId(),
                    "Новый покупатель: " + who, body)
                    .dedup(ev.customerId(), java.time.Duration.ofDays(1)));
        } catch (Exception e) {
            log.warn("admin alert for customer registration failed: {}", e.getMessage());
        }
    }

    /** Антифрод поднял сигнал выше порога тревоги — не ждёт, пока кто-то откроет очередь. */
    @RabbitListener(queues = RabbitTopology.ADMIN_FRAUD_QUEUE)
    public void onFraudSignalRaised(FoodSaveEvent<Object> envelope) {
        try {
            var ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<kz.foodsave.shared.domain.event.fraud.FraudSignalRaisedEvent>() {});
            admin.raise(AdminNotifier.Alert.of("ADMIN_FRAUD_SIGNAL", "SECURITY_ALERT",
                    ev.score() >= 80 ? AdminNotifier.Severity.CRITICAL : AdminNotifier.Severity.WARNING,
                    ev.subjectType(), uuidOrNull(ev.subjectId()),
                    "Подозрительная активность: " + ev.score() + " баллов",
                    orDefault(ev.reason(), "Антифрод") + ". Откройте раздел «Антифрод»."));
        } catch (Exception e) {
            log.warn("admin alert for fraud signal failed: {}", e.getMessage());
        }
    }

    /** Заведение запросило выплату — во входящие; статус выплаты — заведению. */
    @RabbitListener(queues = RabbitTopology.PAYOUT_QUEUE)
    public void onPayoutEvent(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            String partnerId = str(p.get("partnerId"));
            String amount = money(str(p.get("amount")), false);
            String status = str(p.get("status"));
            if ("PAYOUT_REQUESTED".equals(envelope.eventType())) {
                String name = neighbours.partnerName(partnerId);
                admin.raise(AdminNotifier.Alert.of("ADMIN_PAYOUT_REQUESTED", "PAYOUT_REQUESTED",
                        AdminNotifier.Severity.INFO, "Payout", str(p.get("payoutId")),
                        "Запрос выплаты" + (amount.isEmpty() ? "" : " · " + amount),
                        "«" + orDefault(name, "Заведение") + "». Откройте раздел «Выплаты»."));
                return;
            }
            String title;
            String text;
            switch (status) {
                case "APPROVED" -> { title = "Выплата одобрена"; text = amount + " — отправим в ближайший рабочий день"; }
                case "PAID" -> { title = "Выплата отправлена"; text = amount + " ушли на счёт заведения"; }
                case "REJECTED" -> {
                    title = "Выплата отклонена";
                    String reason = str(p.get("reason"));
                    text = amount + (reason.isBlank() ? "" : ". Причина: " + reason);
                }
                case "FAILED" -> { title = "Выплата не прошла"; text = amount + ". Проверьте реквизиты"; }
                default -> { return; }
            }
            Map<String, String> pp = new HashMap<>();
            pp.put("title", title);
            pp.put("text", text.trim());
            notifyPartnerLink(partnerId, "PAYOUT", "PARTNER_PAYOUT_STATUS", pp, "foodsave-partner://payouts");
        } catch (Exception e) {
            log.warn("payout notification failed: {}", e.getMessage());
        }
    }

    /** Отзыв: заведению — «Новый отзыв», команде — если оценка 1–2. */
    @RabbitListener(queues = RabbitTopology.ORDER_REVIEWED_QUEUE)
    public void onOrderReviewed(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            String partnerId = str(p.get("partnerId"));
            int rating = parseInt(str(p.get("rating")));
            if (partnerId.isEmpty() || rating <= 0) return;   // старое событие без полей
            String text = snippet(str(p.get("text")), 140);
            String box = orDefault(str(p.get("boxTitle")), "бокс");
            if ("PUBLISHED".equals(str(p.get("status")))) {
                Map<String, String> pp = new HashMap<>();
                pp.put("rating", String.valueOf(rating));
                pp.put("snippet", text.isEmpty() ? "Покупатель оценил «" + box + "»" : "«" + text + "»");
                notifyPartnerLink(partnerId, "NEW_REVIEW", "PARTNER_REVIEW_RECEIVED", pp, "foodsave-partner://reviews");
            }
            if (rating <= 2) {
                String name = neighbours.partnerName(partnerId);
                admin.raise(AdminNotifier.Alert.of("ADMIN_LOW_RATING", "REVIEW_FLAGGED",
                        AdminNotifier.Severity.WARNING, "Review", uuidOrNull(str(p.get("reviewId"))),
                        "Оценка " + rating + " из 5 · «" + orDefault(name, "заведение") + "»",
                        text.isEmpty() ? box : "«" + text + "»"));
            }
        } catch (Exception e) {
            log.warn("ORDER_REVIEWED handling failed: {}", e.getMessage());
        }
    }

    @RabbitListener(queues = RabbitTopology.REVIEW_REPORTED_QUEUE)
    public void onReviewReported(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            String who = "PARTNER".equalsIgnoreCase(str(p.get("reporterRole"))) ? "Заведение" : "Пользователь";
            admin.raise(AdminNotifier.Alert.of("ADMIN_REVIEW_REPORTED", "REVIEW_FLAGGED",
                    AdminNotifier.Severity.WARNING, "Review", uuidOrNull(str(p.get("reviewId"))),
                    "Жалоба на отзыв",
                    who + " пожаловался" + (str(p.get("reason")).isBlank() ? "" : ": " + str(p.get("reason")))
                            + ". Откройте раздел «Отзывы»."));
        } catch (Exception e) {
            log.warn("REVIEW_REPORTED handling failed: {}", e.getMessage());
        }
    }

    /** Касса не синхронизировалась. Повторы по расписанию — не чаще раза в 6 часов на заведение. */
    @RabbitListener(queues = RabbitTopology.POS_SYNC_FAILED_QUEUE)
    public void onPosSyncFailed(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            String partnerId = str(p.get("partnerId"));
            String name = neighbours.partnerName(partnerId);
            admin.raise(AdminNotifier.Alert.of("ADMIN_POS_SYNC_FAILED", "POS_SYNC_FAILED",
                    AdminNotifier.Severity.WARNING, "Partner", uuidOrNull(partnerId),
                    "Сбой кассы · «" + orDefault(name, "заведение") + "»",
                    orDefault(snippet(str(p.get("error")), 200), "Синхронизация меню не удалась"))
                    .dedup(partnerId, Duration.ofHours(6)));
        } catch (Exception e) {
            log.warn("POS_SYNC_FAILED handling failed: {}", e.getMessage());
        }
    }

    /** Остаток бокса дошёл до нуля. */
    @RabbitListener(queues = RabbitTopology.BOX_SOLD_OUT_QUEUE)
    public void onBoxSoldOut(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = payloadMap(envelope);
            String boxId = str(p.get("boxId"));
            Boolean first = redis.opsForValue().setIfAbsent("notify:sold-out:" + boxId, "1", Duration.ofHours(2));
            if (!Boolean.TRUE.equals(first)) return;
            Map<String, String> pp = new HashMap<>();
            pp.put("boxTitle", orDefault(str(p.get("title")), "Бокс"));
            notifyPartnerLink(str(p.get("partnerId")), "BOX_SOLD", "PARTNER_BOX_SOLD_OUT", pp, "foodsave-partner://boxes");
        } catch (Exception e) {
            log.warn("BOX_SOLD_OUT handling failed: {}", e.getMessage());
        }
    }

    @RabbitListener(queues = RabbitExchanges.Queues.PARTNER_APPROVED)
    public void onPartnerApproved(FoodSaveEvent<Object> envelope) {
        try {
            PartnerApprovedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            Map<String, String> p = new HashMap<>();
            p.put("partnerName", nullToEmpty(ev.name()));
            // Раньше пуш уходил на id заведения как на id человека и в CUSTOMER —
            // не доходил никогда. Теперь владельцу и сотрудникам в FoodSave Partner.
            notifyPartnerLink(ev.partnerId(), null, "PARTNER_APPROVED", p, "foodsave-partner://home");
        } catch (Exception e) {
            log.warn("PARTNER_APPROVED handling failed: {}", e.getMessage());
        }
    }

    /**
     * Заведение выложило бокс — пуш «снова выставил боксы» тем, кто добавил
     * его в избранное: самый ценный retention-канал, человек уже доверяет
     * заведению, поэтому он остаётся в реальном времени. Частоту держит
     * {@link NotificationService} (2 маркетинговых в сутки, 4 часа между ними,
     * тихие часы), а одно заведение — не чаще раза в сутки на человека.
     *
     * <p>Подписчикам зоны «Уведомить меня» пуш на каждый бокс больше не уходит
     * (было до десяти в день): они получают одну персональную подборку в обед
     * и вечером — {@link kz.foodsave.notificationservice.peak.PeakDigestService}.</p>
     */
    @RabbitListener(queues = RabbitTopology.BOX_CREATED_QUEUE)
    public void onBoxCreated(FoodSaveEvent<Object> envelope) {
        try {
            BoxCreatedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            if (exposureRestrictions.isRestricted(UUID.fromString(ev.partnerId()))) {
                log.info("Promotional box push suppressed by SLA partner={}", ev.partnerId());
                return;
            }
            int favSent = 0;
            Instant now = Instant.now();
            for (UUID favoriter : neighbours.partnerFavoriters(ev.partnerId())) {
                // Устройства и входящие записаны на Keycloak-id; user-service мог прислать
                // и внутренний users.id (старая версия) — приводим к Keycloak-id.
                NeighbourClients.Recipient to = neighbours.marketingRecipient(favoriter);
                UUID user = to.userId();
                String key = "notify:favorite:" + user + ":" + ev.partnerId();
                Boolean first = redis.opsForValue().setIfAbsent(key, "1", NEARBY_COOLDOWN);
                if (!Boolean.TRUE.equals(first)) continue;
                boolean allowed = to.allows(
                        kz.foodsave.notificationservice.application.MarketingPolicy.Category.FAVORITES);
                // Текст с конкретикой: заведение, бокс, цена и до скольки забрать — на языке устройства.
                String locale = notifications.customerLocale(user);
                Map<String, String> p = new HashMap<>();
                p.put("partnerName", orDefault(ev.partnerName(), "Любимое заведение"));
                p.put("boxTitle", orDefault(ev.title(), "новый бокс"));
                p.put("price", ev.price() == null ? "" : kz.foodsave.notificationservice.peak.PeakDigestPlanner
                        .money(ev.price().movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValue()));
                p.put("pickupUntil", ev.pickupWindowEnd() == null ? "" : kz.foodsave.notificationservice.peak
                        .PeakDigestPlanner.pickupUntil(ev.pickupWindowStart(), ev.pickupWindowEnd(), now, locale));
                NotificationService.Result r = notifications.send(Channel.PUSH, user, "FAVORITE_PARTNER_RESTOCKED",
                        p, locale, null, "foodsave://box/" + ev.boxId() + "?campaign=favorite_restocked", allowed);
                if (r.success() && r.error() == null) {
                    favSent++;
                } else if (allowed && !kz.foodsave.notificationservice.triggers.MarketingTriggers.isFinal(r)) {
                    // Срезал лимит частоты или пуш не дошёл — заведение не «остывает»: иначе
                    // подборка в пик пропустила бы его, хотя человек о нём ничего не слышал.
                    redis.delete(key);
                }
            }
            log.info("BOX_CREATED box={} partner={} favorites={} (zone subscribers → peak digest)",
                    ev.boxId(), ev.partnerId(), favSent);
        } catch (Exception e) {
            log.warn("BOX_CREATED handling failed: {}", e.getMessage());
        }
    }

    /**
     * «День 0» и 7 / 14 / 30 дней без покупки — считают user-service и analytics-service
     * раз в сутки, отправка и выбор бокса — в
     * {@link kz.foodsave.notificationservice.triggers.MarketingTriggers#reactivation}.
     * Пара (пользователь, триггер) не пушится дважды; если пуш срезал лимит, событие
     * следующего дня отправит его.
     */
    @RabbitListener(queues = RabbitTopology.REACTIVATION_TRIGGER_QUEUE)
    public void onReactivationTrigger(FoodSaveEvent<Object> envelope) {
        try {
            CustomerReactivationTriggerEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            String outcome = triggers.reactivation(ev.trigger(), UUID.fromString(ev.customerId()));
            log.info("REACTIVATION_TRIGGER {} customer={} result={}", ev.trigger(), ev.customerId(), outcome);
        } catch (Exception e) {
            log.warn("REACTIVATION_TRIGGER handling failed: {}", e.getMessage());
        }
    }

    // ────────────────────────── форматирование ──────────────────────────

    /** «сегодня до 23:00», «завтра с 10:00 до 12:00», «15 сентября с 10:00 до 12:00». */
    static String pickupWhen(String startIso, String endIso) {
        ZonedDateTime end = parse(endIso);
        if (end == null) return "в окно выдачи";
        ZonedDateTime start = parse(startIso);
        ZonedDateTime now = ZonedDateTime.now(KZ);
        // Окно 10:00–02:00 — «сегодня с 10:00 до 02:00»: день берём по началу, если оно впереди.
        boolean upcoming = start != null && start.isAfter(now);
        String day = dayWord((upcoming ? start : end).toLocalDate(), now.toLocalDate());
        if (!upcoming) {
            return day + " до " + end.format(HH_MM);
        }
        return day + " с " + start.format(HH_MM) + " до " + end.format(HH_MM);
    }

    private static String dayWord(LocalDate day, LocalDate today) {
        if (day.equals(today)) return "сегодня";
        if (day.equals(today.plusDays(1))) return "завтра";
        return day.format(DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("ru")));
    }

    private static ZonedDateTime parse(String iso) {
        if (iso == null || iso.isBlank()) return null;
        try {
            return Instant.parse(iso).atZone(KZ);
        } catch (Exception e) {
            return null;
        }
    }

    /** «350 м», «1,2 км». */
    static String distanceText(double meters) {
        if (meters < 1000) return Math.max(50, Math.round(meters / 50.0) * 50) + " м";
        return BigDecimal.valueOf(meters / 1000.0).setScale(1, RoundingMode.HALF_UP)
                .toPlainString().replace('.', ',') + " км";
    }

    private static String orderLink(String orderId) {
        return orderId == null ? null : "foodsave://orders/" + orderId;
    }

    /** «Причина: » на языке уведомления — причину пишет заведение, переводить её нечем. */
    private static String reasonPrefix(String locale) {
        return switch (locale == null ? "ru" : locale.toLowerCase()) {
            case "kk", "kz" -> "Себебі: ";
            case "en" -> "Reason: ";
            default -> "Причина: ";
        };
    }

    /** Technical cancellation codes stay useful in analytics but never leak into a customer push. */
    private static String cancellationReasonText(String code, String locale) {
        if (code == null || code.isBlank()) return "";
        String key = code.trim().toLowerCase(Locale.ROOT);
        boolean kk = "kk".equalsIgnoreCase(locale) || "kz".equalsIgnoreCase(locale);
        boolean en = "en".equalsIgnoreCase(locale);
        return switch (key) {
            case "stock_out" -> kk ? "Тауар таусылды" : en ? "The item is no longer available" : "Товар закончился";
            case "sold_offline" -> kk ? "Тауар офлайн сатылып кетті" : en ? "The item was sold offline" : "Товар продали офлайн";
            case "closing" -> kk ? "Мекеме жабылып қалды" : en ? "The venue has closed" : "Заведение закрылось";
            case "price_wrong" -> kk ? "Бағасы дұрыс көрсетілмеген" : en ? "The listed price was incorrect" : "Цена была указана неверно";
            case "customer_request" -> kk ? "Клиенттің өтініші" : en ? "Customer request" : "По просьбе покупателя";
            case "other" -> kk ? "Мекеме себебін нақтыламады" : en ? "The venue did not specify a reason" : "Заведение не указало причину";
            default -> code.trim();
        };
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }

    private Map<String, Object> payloadMap(FoodSaveEvent<Object> envelope) {
        Map<String, Object> m = mapper.convertValue(envelope.payload(), new TypeReference<Map<String, Object>>() {});
        return m == null ? Map.of() : m;
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private static int parseInt(String s) {
        try { return (int) Math.round(Double.parseDouble(s)); } catch (Exception e) { return 0; }
    }

    private static String uuidOrNull(String s) {
        try { return s == null || s.isBlank() ? null : UUID.fromString(s).toString(); } catch (Exception e) { return null; }
    }

    static String snippet(String s, int max) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() <= max ? t : t.substring(0, max - 1).trim() + "…";
    }

    /** «12 500 ₸». amountCents — в тиынах. */
    static String money(String raw, boolean cents) {
        if (raw == null || raw.isBlank()) return "";
        try {
            BigDecimal v = new BigDecimal(raw);
            if (cents) v = v.movePointLeft(2);
            java.text.DecimalFormatSymbols sym = new java.text.DecimalFormatSymbols(Locale.forLanguageTag("ru"));
            sym.setGroupingSeparator(' ');
            return new java.text.DecimalFormat("#,##0", sym).format(v.setScale(0, RoundingMode.HALF_UP)) + " ₸";
        } catch (Exception e) {
            return "";
        }
    }
}
