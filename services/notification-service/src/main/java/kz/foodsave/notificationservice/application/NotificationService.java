package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.Channel;
import kz.foodsave.notificationservice.domain.DeliveryLog;
import kz.foodsave.notificationservice.domain.InAppNotification;
import kz.foodsave.notificationservice.domain.NotificationTemplate;
import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.notificationservice.domain.UserDevice;
import kz.foodsave.notificationservice.sender.ChannelSender;
import kz.foodsave.notificationservice.sender.PushSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final String DEFAULT_LOCALE = "ru";

    private final Repos.TemplateRepo templates;
    private final Repos.UserDeviceRepo devices;
    private final Repos.DeliveryLogRepo deliveryLog;
    private final Repos.InAppNotificationRepo inbox;
    private final StringRedisTemplate redis;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final Map<Channel, ChannelSender> senders = new EnumMap<>(Channel.class);
    private final PushSender push;
    private final PlatformSettingsService platformSettings;
    private final MarketingGuard guard;
    private final kz.foodsave.notificationservice.grpc.NeighbourClients neighbours;
    private final PushSentPublisher sentEvents;

    public NotificationService(Repos.TemplateRepo templates,
                               Repos.UserDeviceRepo devices,
                               Repos.DeliveryLogRepo deliveryLog,
                               Repos.InAppNotificationRepo inbox,
                               StringRedisTemplate redis,
                               org.springframework.jdbc.core.JdbcTemplate jdbc,
                               List<ChannelSender> senderList,
                               PushSender push,
                               PlatformSettingsService platformSettings,
                               MarketingGuard guard,
                               kz.foodsave.notificationservice.grpc.NeighbourClients neighbours,
                               PushSentPublisher sentEvents) {
        this.templates = templates;
        this.devices = devices;
        this.deliveryLog = deliveryLog;
        this.inbox = inbox;
        this.redis = redis;
        this.jdbc = jdbc;
        for (ChannelSender s : senderList) senders.put(s.channel(), s);
        this.push = push;
        this.platformSettings = platformSettings;
        this.guard = guard;
        this.neighbours = neighbours;
        this.sentEvents = sentEvents;
    }

    // ───────────────────── доставка пуша на устройства ─────────────────────

    /** Исход по одному устройству — для журнала и для «Тестового уведомления» в админке. */
    public record DeviceResult(UUID deviceId, UUID userId, String platform, String appContext, String tokenTail,
                               String status, String error, boolean deactivated) {}

    public record PushReport(int sent, int failed, List<DeviceResult> devices) {}

    static String tokenTail(String token) {
        if (token == null) return null;
        return token.length() <= 8 ? token : "…" + token.substring(token.length() - 8);
    }

    /** Один телефон может числиться за пользователем несколько раз (повторные регистрации). */
    private static List<UserDevice> distinctByToken(List<UserDevice> list) {
        Map<String, UserDevice> byToken = new java.util.LinkedHashMap<>();
        for (UserDevice d : list) byToken.putIfAbsent(d.getFcmToken(), d);
        return new java.util.ArrayList<>(byToken.values());
    }

    /**
     * К чему относится отправка: строка во входящих у каждого получателя (её id
     * приложение возвращает в событии открытия пуша), кампания и рассылка.
     *
     * @param title    подпись для отчёта (заголовок рассылки), может быть null
     * @param customer пуш покупателю — о дошедших сообщаем в аналитику
     */
    record Attribution(Map<UUID, UUID> inboxIdByUser, String campaignId, UUID broadcastId, String title,
                       boolean customer) {
        static final Attribution NONE = new Attribution(Map.of(), null, null, null, false);

        static Attribution single(UUID userId, UUID notificationId, String campaignId, boolean customer) {
            return new Attribution(notificationId == null ? Map.of() : Map.of(userId, notificationId),
                    campaignId, null, null, customer);
        }
    }

    /** То, что кладём в data каждого пуша: по этим полям приложение привязывает открытие к отправке. */
    static Map<String, String> pushData(UUID notificationId, String campaignId, String templateId, String deepLink) {
        Map<String, String> data = new java.util.HashMap<>();
        if (notificationId != null) data.put("notificationId", notificationId.toString());
        if (campaignId != null && !campaignId.isBlank()) data.put("campaignId", campaignId);
        if (templateId != null && !templateId.isBlank()) data.put("templateId", templateId);
        if (deepLink != null && !deepLink.isBlank()) data.put("deepLink", deepLink);
        return data;
    }

    /**
     * Пуш с одинаковым содержимым на устройства одного или нескольких людей —
     * одним multicast. Каждое устройство — строка в delivery_log; токены, которые
     * FCM назвал мёртвыми навсегда, сразу отключаем.
     */
    PushReport deliverPush(List<UserDevice> targets, String templateId, String title, String body,
                           Map<String, String> data, Attribution attribution) {
        List<UserDevice> list = distinctByToken(targets);
        List<PushSender.Outcome> outcomes = push.sendMulticast(
                list.stream().map(UserDevice::getFcmToken).toList(), title, body, data);
        return record(list, outcomes, templateId, attribution);
    }

    private PushReport record(List<UserDevice> list, List<PushSender.Outcome> outcomes, String templateId,
                              Attribution attribution) {
        List<DeliveryLog> logs = new java.util.ArrayList<>(list.size());
        List<DeviceResult> results = new java.util.ArrayList<>(list.size());
        java.util.Set<String> dead = new java.util.LinkedHashSet<>();
        Map<UUID, Integer> sentByUser = new java.util.LinkedHashMap<>();
        int sent = 0, failed = 0;
        for (int i = 0; i < list.size(); i++) {
            UserDevice d = list.get(i);
            PushSender.Outcome o = outcomes.get(i);
            UUID notificationId = attribution.inboxIdByUser().get(d.getUserId());
            if (o.success()) {
                sent++;
                sentByUser.merge(d.getUserId(), 1, Integer::sum);
                logs.add(new DeliveryLog(d.getUserId(), Channel.PUSH, templateId, d.getFcmToken(),
                        DeliveryLog.Status.SENT, o.messageId(), null)
                        .attributed(notificationId, attribution.campaignId(), attribution.broadcastId()));
            } else {
                failed++;
                if (o.permanent()) dead.add(d.getFcmToken());
                logs.add(new DeliveryLog(d.getUserId(), Channel.PUSH, templateId, d.getFcmToken(),
                        DeliveryLog.Status.FAILED, null,
                        o.permanent() ? o.error() + " (токен отключён)" : o.error())
                        .attributed(notificationId, attribution.campaignId(), attribution.broadcastId()));
            }
            results.add(new DeviceResult(d.getId(), d.getUserId(), d.getPlatform(), d.getAppContext(),
                    tokenTail(d.getFcmToken()), o.success() ? "SENT" : "FAILED", o.error(), o.permanent()));
        }
        if (!logs.isEmpty()) deliveryLog.saveAll(logs);
        if (!dead.isEmpty()) {
            int n = devices.deactivateTokens(dead);
            log.info("deactivated {} device rows for {} dead FCM tokens (template={})", n, dead.size(), templateId);
        }
        if (attribution.customer()) {
            sentByUser.forEach((user, count) -> sentEvents.published(attribution.inboxIdByUser().get(user), user,
                    templateId, attribution.campaignId(), attribution.broadcastId(), attribution.title(), count));
        }
        return new PushReport(sent, failed, results);
    }

    /** Пуш не ушёл из-за правил (настройки, тихие часы, лимит) — строка в журнале с причиной. */
    private void logSuppressed(UUID userId, String templateId, String reason, String campaignId, UUID broadcastId,
                               UUID notificationId) {
        deliveryLog.save(new DeliveryLog(userId, Channel.PUSH, templateId, null,
                DeliveryLog.Status.SKIPPED, null, reason).attributed(notificationId, campaignId, broadcastId));
    }

    /** ru / kz / en — как записаны шаблоны. Приложение присылает и «kk», и «kk-KZ». */
    public static String normalizeLocale(String locale) {
        if (locale == null || locale.isBlank()) return DEFAULT_LOCALE;
        String l = locale.trim().toLowerCase(java.util.Locale.ROOT);
        if (l.startsWith("kk") || l.startsWith("kz")) return "kz";
        if (l.startsWith("en")) return "en";
        return DEFAULT_LOCALE;
    }

    /** Язык пуша: тот, что передали, иначе язык последнего активного устройства получателя. */
    public static String resolveLocale(String requested, List<UserDevice> userDevices) {
        if (requested != null && !requested.isBlank()) return normalizeLocale(requested);
        return userDevices.stream()
                .max(java.util.Comparator.comparing(UserDevice::getUpdatedAt,
                        java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())))
                .map(d -> normalizeLocale(d.getLocale()))
                .orElse(DEFAULT_LOCALE);
    }

    private Result skipped(UUID userId, String templateId) {
        deliveryLog.save(new DeliveryLog(userId, Channel.PUSH, templateId, null,
                DeliveryLog.Status.SKIPPED, null, "Тип выключен в настройках платформы"));
        return new Result(false, null, "disabled by platform settings");
    }

    public Result send(Channel channel, UUID userId, String templateId,
                       Map<String, String> params, String locale, String overrideTarget) {
        return send(channel, userId, templateId, params, locale, overrideTarget, null, true);
    }

    /**
     * @param deepLink куда вести по нажатию — сохраняется во входящих
     * @param pushAllowed false — только во входящие, без пуша на телефон
     *                    (пользователь выключил пуши или сейчас его тихие часы)
     */
    public Result send(Channel channel, UUID userId, String templateId,
                       Map<String, String> params, String locale, String overrideTarget,
                       String deepLink, boolean pushAllowed) {
        return send(channel, userId, templateId, params, locale, overrideTarget, deepLink, pushAllowed, "CUSTOMER");
    }

    /**
     * @param appContext CUSTOMER или PARTNER_PRO — в какое приложение: пуш уходит
     *                   только на устройства этого приложения, во входящие — с этой меткой.
     *                   Иначе сотрудник, который сам заказывает боксы, получал бы
     *                   «Новый заказ» в приложение покупателя.
     */
    public Result send(Channel channel, UUID userId, String templateId,
                       Map<String, String> params, String locale, String overrideTarget,
                       String deepLink, boolean pushAllowed, String appContext) {
        String ctx = appContext == null || appContext.isBlank() ? "CUSTOMER" : appContext;
        if (!platformSettings.templateEnabled(templateId)) {
            return skipped(userId, templateId);
        }
        boolean isPush = channel == Channel.PUSH;
        List<UserDevice> userDevices = isPush
                ? devices.findByUserIdAndAppContextAndActiveTrue(userId, ctx) : List.of();
        // Язык не передали (избранное, возврат, пуши заведению) — берём язык устройства,
        // а не всегда русский.
        String loc = resolveLocale(locale, userDevices);
        var pk = new NotificationTemplate.Pk(templateId, loc, channel.name());
        NotificationTemplate t = templates.findByPk(pk).orElse(null);
        if (t == null && !DEFAULT_LOCALE.equals(loc)) {
            t = templates.findByPk(new NotificationTemplate.Pk(templateId, DEFAULT_LOCALE, channel.name()))
                    .orElse(null);
        }
        if (t == null) {
            return logFail(userId, channel, templateId, overrideTarget,
                    "Template not found: " + templateId + " " + loc + " " + channel);
        }
        String title = TemplateRenderer.render(t.getTitle(), params);
        String body = TemplateRenderer.render(t.getBody(), params);
        String campaignId = PushAttribution.campaignId(templateId, deepLink, null);
        // Маркетинг покупателю (избранное, подборка, напоминания вернуться) — по правилам
        // частоты. Не прошёл — ни баннера, ни строки во входящих: иначе лента забивается
        // десятком одинаковых «боксов рядом» в день. Лимит засчитываем, только когда
        // есть устройство: человеку без телефона он не должен сгорать.
        boolean marketing = isPush && "CUSTOMER".equals(ctx) && MarketingPolicy.isMarketing(templateId);
        if (marketing) {
            MarketingPolicy.Priority priority = MarketingPolicy.priority(templateId);
            String blocked = !pushAllowed ? MarketingGuard.BY_PREFERENCES : guard.check(userId, priority);
            if (blocked == null && !userDevices.isEmpty()) blocked = guard.claim(userId, priority);
            if (blocked != null) {
                logSuppressed(userId, templateId, blocked, campaignId, null, null);
                return new Result(true, null, blocked);
            }
            // Контрольная группа: всё как у остальных (те же проверки, лимит засчитан), но пуш
            // и строка во входящих не создаются. В аналитику уходит «мог бы получить» —
            // по нему заказы контрольной группы сравниваются с заказами получивших.
            if (!userDevices.isEmpty() && guard.inControlGroup(userId)) {
                logSuppressed(userId, templateId, MarketingGuard.CONTROL_GROUP, campaignId, null, null);
                sentEvents.withheld(userId, templateId, campaignId);
                return new Result(true, null, MarketingGuard.CONTROL_GROUP);
            }
        }
        InAppNotification saved = inbox.save(
                new InAppNotification(userId, templateId, channel, title, body, deepLink, ctx));

        if (isPush) {
            if (!pushAllowed) {
                return new Result(true, null, MarketingGuard.BY_PREFERENCES);
            }
            Result r = sendPush(userId, templateId, title, body, ctx, saved.getId(), deepLink, campaignId, userDevices);
            // Ни одно устройство не приняло пуш — лимит частоты возвращаем.
            if (marketing && !r.success() && !userDevices.isEmpty()) guard.release(userId);
            return r;
        }
        return sendSingle(channel, userId, templateId, overrideTarget, title, body);
    }

    private static final java.time.ZoneId ALMATY = java.time.ZoneId.of("Asia/Almaty");

    /** Пуши заведению о заказах — в громкий канал «Заказы» (свой звук и вибрация). */
    static final java.util.Set<String> LOUD_PARTNER_TEMPLATES =
            java.util.Set.of("PARTNER_NEW_ORDER", "PARTNER_ORDER_CANCELLED", "PARTNER_PICKUP_SOON");

    private Result sendPush(UUID userId, String templateId, String title, String body, String appContext,
                            UUID notificationId, String deepLink, String campaignId, List<UserDevice> userDevices) {
        if (userDevices.isEmpty()) {
            return logFail(userId, Channel.PUSH, templateId, null, "No active devices (" + appContext + ")");
        }
        // notificationId и campaignId приложение возвращает в событии открытия пуша —
        // по ним открытие сводится со строкой delivery_log и с кампанией.
        Map<String, String> data = pushData(notificationId, campaignId, templateId, deepLink);
        if ("PARTNER_PRO".equals(appContext) && LOUD_PARTNER_TEMPLATES.contains(templateId)) {
            data.put(PushSender.CHANNEL_KEY, PushSender.ORDERS_CHANNEL);
        }
        PushReport r = deliverPush(userDevices, templateId, title, body, data,
                Attribution.single(userId, notificationId, campaignId, "CUSTOMER".equals(appContext)));
        boolean ok = r.sent() > 0;
        return new Result(ok, null, ok ? null : "All push deliveries failed (" + r.failed() + ")");
    }

    private Result sendSingle(Channel channel, UUID userId, String templateId,
                              String target, String title, String body) {
        if (target == null || target.isBlank()) {
            return logFail(userId, channel, templateId, null,
                    "No target (phone/email) provided for " + channel);
        }
        ChannelSender sender = senders.get(channel);
        if (sender == null) {
            return logFail(userId, channel, templateId, target, "No sender for channel " + channel);
        }
        try {
            String msgId = sender.send(target, title, body);
            deliveryLog.save(new DeliveryLog(userId, channel, templateId, target,
                    DeliveryLog.Status.SENT, msgId, null));
            return new Result(true, msgId, null);
        } catch (Exception e) {
            deliveryLog.save(new DeliveryLog(userId, channel, templateId, target,
                    DeliveryLog.Status.FAILED, null, e.getMessage()));
            return new Result(false, null, e.getMessage());
        }
    }

    public BulkResult bulkPush(List<UUID> userIds, String title, String body) {
        return bulkPush(userIds, null, title, body, "CUSTOMER");
    }

    /**
     * Admin broadcasts went straight to FCM and never wrote an
     * {@link InAppNotification} row — the push landed on the phone but the
     * in-app "Уведомления" screen (which reads {@code /me/notifications})
     * never showed it. Every recipient now gets an inbox row first, exactly
     * like the single-user {@link #send} path already does.
     */
    public BulkResult bulkPush(List<UUID> userIds, String templateId, String title, String body, String appContext) {
        // Строку во входящие получает каждый, пуш — только устройства нужного
        // приложения (раньше уходил и в партнёрское приложение того же человека).
        FanoutResult r = fanout(null, userIds, templateId, title, body, appContext);
        return new BulkResult(r.sent(), r.failed());
    }

    private static final int INBOX_BATCH = 1000;

    /**
     * Рассылка: строка во входящих КАЖДОМУ получателю (пачками, одним
     * batch-insert на тысячу), пуш — только на живые устройства этого
     * приложения. Так сообщение видят и те, у кого пуши выключены.
     *
     * @param broadcastId рассылка, к которой привязать строки (для «Прочитали N из M»), может быть null
     * @return sent/failed — по устройствам; inboxCount — сколько строк легло во входящие
     */
    public FanoutResult fanout(UUID broadcastId, java.util.Collection<UUID> recipients, String templateId,
                               String title, String body, String appContext) {
        String ctx = appContext == null || appContext.isBlank() ? "CUSTOMER" : appContext;
        String text = body == null ? "" : body;
        Map<UUID, UUID> inboxIdByUser = new java.util.LinkedHashMap<>();
        for (UUID u : recipients) if (u != null) inboxIdByUser.putIfAbsent(u, UUID.randomUUID());

        java.sql.Timestamp now = java.sql.Timestamp.from(Instant.now());
        List<Object[]> rows = new java.util.ArrayList<>(INBOX_BATCH);
        for (var e : inboxIdByUser.entrySet()) {
            rows.add(new Object[]{e.getValue(), e.getKey(), templateId, Channel.PUSH.name(),
                    title, text, now, ctx, broadcastId});
            if (rows.size() == INBOX_BATCH) { insertInboxRows(rows); rows.clear(); }
        }
        if (!rows.isEmpty()) insertInboxRows(rows);

        // Одним запросом все устройства приложения, а не по запросу на человека;
        // отправка — пачками по 500 (у каждого свой notificationId).
        List<UserDevice> targets = new java.util.ArrayList<>();
        for (UserDevice d : distinctByToken(devices.findByAppContextAndActiveTrue(ctx))) {
            if (inboxIdByUser.containsKey(d.getUserId())) targets.add(d);
        }
        boolean customer = "CUSTOMER".equals(ctx);
        String campaignId = PushAttribution.campaignId(templateId, null, broadcastId);
        // Рассылка и сообщение автоматизации покупателю: пуш всем, кто не выключил пуши и
        // тип «Акции» (отдельное согласие на рекламу не требуется — решение владельца), но
        // не в тихие часы и в пределах лимита частоты. Во входящих сообщение есть у всех.
        // Контрольная группа рассылки получает: это ручные и часто служебные сообщения.
        java.util.Set<UUID> claimed = customer
                ? marketingPushAllowed(targets, templateId, campaignId, broadcastId, inboxIdByUser)
                : java.util.Set.of();
        if (customer) targets.removeIf(d -> !claimed.contains(d.getUserId()));
        // Нажатие на пуш рассылки открывает входящие, где виден весь текст; без маршрута
        // приложение не узнаёт о нажатии и не присылает событие открытия.
        String link = customer ? "/notifications" : null;
        List<PushSender.Request> requests = targets.stream()
                .map(d -> new PushSender.Request(d.getFcmToken(), title, text,
                        pushData(inboxIdByUser.get(d.getUserId()), campaignId, templateId, link)))
                .toList();
        PushReport report = record(targets, push.sendBatch(requests), templateId,
                new Attribution(inboxIdByUser, campaignId, broadcastId, title, customer));
        releaseUnsent(claimed, report);
        int sent = report.sent(), failed = report.failed();
        log.info("fanout broadcast={} inbox={} pushSent={} pushFailed={}", broadcastId,
                inboxIdByUser.size(), sent, failed);
        return new FanoutResult(inboxIdByUser.size(), sent, failed);
    }

    /**
     * Кому из владельцев устройств можно отправить маркетинговый пуш прямо сейчас.
     * Прошедшим лимит частоты сразу засчитывается; остальным — строка SKIPPED с причиной.
     *
     * @param optedIn null — проверить здесь, что пуши у человека включены (настройки из
     *                user-service); иначе уже известный список тех, кому можно
     */
    private java.util.Set<UUID> marketingPushAllowed(List<UserDevice> targets, String templateId, String campaignId,
                                                     UUID broadcastId, Map<UUID, UUID> inboxIdByUser,
                                                     java.util.Set<UUID> optedIn) {
        java.time.LocalTime now = java.time.LocalTime.now(ALMATY);
        java.util.Set<UUID> allowed = new java.util.LinkedHashSet<>();
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        for (UserDevice d : targets) {
            UUID user = d.getUserId();
            if (!seen.add(user)) continue;
            // Рассылка относится к настройке «Акции»; настройки неизвестны — шлём (по умолчанию включено).
            boolean consent = optedIn != null ? optedIn.contains(user)
                    : MarketingPolicy.allowed(neighbours.preferences(user), MarketingPolicy.Category.PROMO, now, true);
            String blocked = consent ? guard.claim(user, MarketingPolicy.Priority.ONBOARDING) : MarketingGuard.BY_PREFERENCES;
            if (blocked == null) allowed.add(user);
            else logSuppressed(user, templateId, blocked, campaignId, broadcastId, inboxIdByUser.get(user));
        }
        return allowed;
    }

    private java.util.Set<UUID> marketingPushAllowed(List<UserDevice> targets, String templateId, String campaignId,
                                                     UUID broadcastId, Map<UUID, UUID> inboxIdByUser) {
        return marketingPushAllowed(targets, templateId, campaignId, broadcastId, inboxIdByUser, null);
    }

    /** Засчитали лимит, а ни одно устройство пуш не приняло — возвращаем. */
    private void releaseUnsent(java.util.Set<UUID> claimed, PushReport report) {
        if (claimed.isEmpty()) return;
        java.util.Set<UUID> delivered = new java.util.HashSet<>();
        for (DeviceResult r : report.devices()) if ("SENT".equals(r.status())) delivered.add(r.userId());
        for (UUID user : claimed) if (!delivered.contains(user)) guard.release(user);
    }

    /** Текст одного получателя персональной рассылки; deepLink — что открыть по нажатию. */
    public record Personal(String title, String body, String deepLink) {}

    /**
     * Как {@link #fanout}, но у каждого получателя свой текст. Пуш уходит только
     * тем, кто есть в {@code pushTo} (разрешил рекламу и сейчас не тихие часы);
     * во входящие — всем из {@code messages}.
     */
    public FanoutResult fanoutPersonal(UUID broadcastId, Map<UUID, Personal> messages, java.util.Set<UUID> pushTo,
                                       String templateId) {
        String ctx = "CUSTOMER";
        Map<UUID, UUID> inboxIdByUser = new java.util.LinkedHashMap<>();
        java.sql.Timestamp now = java.sql.Timestamp.from(Instant.now());
        List<Object[]> rows = new java.util.ArrayList<>(INBOX_BATCH);
        for (var e : messages.entrySet()) {
            UUID id = UUID.randomUUID();
            inboxIdByUser.put(e.getKey(), id);
            rows.add(new Object[]{id, e.getKey(), templateId, Channel.PUSH.name(),
                    e.getValue().title(), e.getValue().body(), now, ctx, broadcastId});
            if (rows.size() == INBOX_BATCH) { insertInboxRows(rows); rows.clear(); }
        }
        if (!rows.isEmpty()) insertInboxRows(rows);

        List<UserDevice> targets = new java.util.ArrayList<>();
        for (UserDevice d : distinctByToken(devices.findByAppContextAndActiveTrue(ctx))) {
            if (messages.containsKey(d.getUserId())) targets.add(d);
        }
        String campaignId = PushAttribution.campaignId(templateId, null, broadcastId);
        // Согласие и тихие часы человека уже учтены в pushTo; здесь — тихие часы
        // платформы и лимит частоты, как у остального маркетинга.
        java.util.Set<UUID> claimed = marketingPushAllowed(targets, templateId, campaignId, broadcastId,
                inboxIdByUser, pushTo);
        targets.removeIf(d -> !claimed.contains(d.getUserId()));
        List<PushSender.Request> requests = targets.stream().map(d -> {
            Personal m = messages.get(d.getUserId());
            String link = m.deepLink() == null || m.deepLink().isBlank() ? "/notifications" : m.deepLink();
            return new PushSender.Request(d.getFcmToken(), m.title(), m.body(),
                    pushData(inboxIdByUser.get(d.getUserId()), campaignId, templateId, link));
        }).toList();
        PushReport report = record(targets, push.sendBatch(requests), templateId,
                new Attribution(inboxIdByUser, campaignId, broadcastId, null, true));
        releaseUnsent(claimed, report);
        log.info("personal fanout broadcast={} inbox={} pushSent={} pushFailed={}", broadcastId,
                inboxIdByUser.size(), report.sent(), report.failed());
        return new FanoutResult(inboxIdByUser.size(), report.sent(), report.failed());
    }

    private void insertInboxRows(List<Object[]> rows) {
        jdbc.batchUpdate("""
                INSERT INTO notifications.in_app_notifications
                    (id, user_id, template_id, channel, title, body, created_at, app_context, broadcast_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows);
    }

    /**
     * Сообщение одному покупателю без шаблона: от поддержки или из карточки
     * клиента. Во входящие — всегда, пуш — если разрешён и есть устройство.
     *
     * @param notificationId заранее известный id строки (id сообщения тикета) или null;
     *                       если такая строка уже есть — повторная доставка, ничего не делаем
     * @param inboxDeepLink  куда ведёт нажатие во входящих (null — просто отметить прочитанным)
     * @param pushRoute      куда ведёт нажатие на пуш (обычно /notifications, где виден весь текст)
     */
    public DirectResult sendDirect(UUID notificationId, UUID userId, String templateId, String title,
                                   String body, String inboxDeepLink, String pushRoute, boolean pushAllowed) {
        if (notificationId != null && inbox.existsById(notificationId)) {
            return new DirectResult(notificationId, false, 0, "Уже доставлено");
        }
        InAppNotification saved = inbox.save(InAppNotification.withId(notificationId, userId, templateId,
                Channel.PUSH, title, body, inboxDeepLink, "CUSTOMER"));
        if (!pushAllowed) {
            return new DirectResult(saved.getId(), false, 0, "Пуши выключены у покупателя");
        }
        List<UserDevice> userDevices = devices.findByUserIdAndAppContextAndActiveTrue(userId, "CUSTOMER");
        if (userDevices.isEmpty()) {
            return new DirectResult(saved.getId(), false, 0, "Нет устройства с включёнными пушами");
        }
        String campaignId = PushAttribution.campaignId(templateId, null, null);
        Map<String, String> data = pushData(saved.getId(), campaignId, templateId, pushRoute);
        PushReport r = deliverPush(userDevices, templateId, title, body, data,
                Attribution.single(userId, saved.getId(), campaignId, true));
        int sent = r.sent();
        return new DirectResult(saved.getId(), sent > 0, sent, sent > 0 ? null : "Пуш не доставлен");
    }

    @Transactional(readOnly = true)
    public List<InAppNotification> byIds(java.util.Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : inbox.findByIdIn(ids);
    }

    /**
     * Оповещение команде платформы.
     *
     * <p>События, которые нельзя пропустить — заявка заведения, спорный возврат,
     * сбой интеграции — должны догонять администратора вне приложения. Шлём на
     * все устройства, где открыта админка, а не конкретному человеку: дежурный
     * меняется, а очередь общая.</p>
     */
    public BulkResult alertAdmins(String title, String body) {
        return alertAdmins("ADMIN_ALERT", title, body, "/admin/inbox");
    }

    /**
     * @param templateId тип оповещения (ADMIN_*) — для журнала доставки
     * @param deepLink   куда вести по нажатию (раздел админки), может быть null
     */
    public BulkResult alertAdmins(String templateId, String title, String body, String deepLink) {
        List<UserDevice> adminDevices = devices.findByAppContextAndActiveTrue("ADMIN");
        if (adminDevices.isEmpty()) return new BulkResult(0, 0);
        Map<String, String> data = new java.util.HashMap<>();
        if (deepLink != null && !deepLink.isBlank()) data.put("deepLink", deepLink);
        PushReport r = deliverPush(adminDevices, templateId, title, body, data, Attribution.NONE);
        log.info("admin alert '{}' sent={} failed={}", title, r.sent(), r.failed());
        return new BulkResult(r.sent(), r.failed());
    }

    /**
     * «Тестовое уведомление» из админки: строка во входящие нужного приложения
     * и пуш на все его активные устройства с исходом по каждому. Выключатели
     * платформы на тест не действуют — он для проверки доставки.
     */
    public TestResult sendTest(java.util.Collection<UUID> userIds, String appContext, String title, String body) {
        String ctx = appContext == null || appContext.isBlank() ? "CUSTOMER" : appContext;
        String t = title == null || title.isBlank() ? "Тестовое уведомление" : title.trim();
        String b = body == null || body.isBlank() ? "Проверка доставки FoodSave. Всё работает." : body.trim();
        String link = switch (ctx) {
            case "PARTNER_PRO" -> "foodsave-partner://notifications";
            case "ADMIN" -> "/admin/notifications";
            default -> "/notifications";
        };
        int inboxSaved = 0;
        List<UserDevice> targets = new java.util.ArrayList<>();
        Map<UUID, UUID> inboxIds = new java.util.HashMap<>();
        for (UUID u : new java.util.LinkedHashSet<>(userIds)) {
            if (!"ADMIN".equals(ctx)) {
                InAppNotification saved = inbox.save(new InAppNotification(u, "ADMIN_TEST", Channel.PUSH, t, b, null, ctx));
                inboxIds.put(u, saved.getId());
                inboxSaved++;
            }
            targets.addAll(devices.findByUserIdAndAppContextAndActiveTrue(u, ctx));
        }
        if (targets.isEmpty()) {
            for (UUID u : userIds) {
                deliveryLog.save(new DeliveryLog(u, Channel.PUSH, "ADMIN_TEST", null,
                        DeliveryLog.Status.FAILED, null, "No active devices (" + ctx + ")"));
            }
            return new TestResult(List.copyOf(userIds), inboxSaved, 0, 0,
                    "Нет активных устройств в приложении " + appLabel(ctx), List.of());
        }
        List<UserDevice> list = distinctByToken(targets);
        List<PushSender.Request> requests = list.stream().map(d -> {
            Map<String, String> data = new java.util.HashMap<>();
            UUID inboxId = inboxIds.get(d.getUserId());
            if (inboxId != null) data.put("notificationId", inboxId.toString());
            if (link != null) data.put("deepLink", link);
            return new PushSender.Request(d.getFcmToken(), t, b, data);
        }).toList();
        PushReport r = record(list, push.sendBatch(requests), "ADMIN_TEST",
                new Attribution(inboxIds, null, null, null, false));
        String note = r.sent() > 0 ? null : "Ни одно устройство не приняло пуш";
        return new TestResult(List.copyOf(userIds), inboxSaved, r.sent(), r.failed(), note, r.devices());
    }

    private static String appLabel(String ctx) {
        return switch (ctx) {
            case "PARTNER_PRO" -> "FoodSave Partner";
            case "ADMIN" -> "админки";
            default -> "покупателя";
        };
    }

    public record TestResult(List<UUID> recipients, int inboxSaved, int sent, int failed, String note,
                             List<DeviceResult> devices) {}

    /** Активные устройства приложения (для выбора получателя теста). */
    @Transactional(readOnly = true)
    public List<UserDevice> activeDevices(String appContext) {
        return devices.findByAppContextAndActiveTrue(appContext);
    }

    @Transactional(readOnly = true)
    public List<UserDevice> activeDevices(UUID userId, String appContext) {
        return devices.findByUserIdAndAppContextAndActiveTrue(userId, appContext);
    }

    /** Язык пушей покупателя: язык его последнего активного устройства, иначе русский. */
    @Transactional(readOnly = true)
    public String customerLocale(UUID userId) {
        return resolveLocale(null, devices.findByUserIdAndAppContextAndActiveTrue(userId, "CUSTOMER"));
    }

    @Transactional(readOnly = true)
    public List<UserDevice> devicesOf(UUID userId) {
        return devices.findByUserIdOrderByUpdatedAtDesc(userId);
    }

    @Transactional(readOnly = true)
    public List<DeliveryLog> recentDeliveries(UUID userId, DeliveryLog.Status status, String templateId, int limit) {
        return deliveryLog.recent(userId, status, templateId,
                org.springframework.data.domain.PageRequest.of(0, Math.min(Math.max(limit, 1), 500)));
    }

    /** Выход из аккаунта: телефон больше не получает пуши этого человека. */
    public int unregisterDevice(UUID userId, String fcmToken) {
        return devices.deactivateForUser(fcmToken, userId);
    }

    private Result logFail(UUID userId, Channel ch, String tplId, String target, String err) {
        deliveryLog.save(new DeliveryLog(userId, ch, tplId, target,
                DeliveryLog.Status.FAILED, null, err));
        log.warn("notification failed: user={} channel={} template={} err={}", userId, ch, tplId, err);
        return new Result(false, null, err);
    }

    public UserDevice registerDevice(UUID userId, String fcmToken, String locale, String platform) {
        return registerDevice(userId, fcmToken, locale, platform, "CUSTOMER");
    }

    public UserDevice registerDevice(UUID userId, String fcmToken, String locale, String platform, String appContext) {
        String ctx = appContext == null || appContext.isBlank() ? "CUSTOMER" : appContext;
        String loc = locale == null || locale.isBlank() ? "ru" : locale;
        devices.upsert(UUID.randomUUID(), userId, fcmToken, loc, platform, ctx);
        devices.deactivateForOtherUsers(fcmToken, ctx, userId);
        return devices.findByUserIdAndFcmTokenAndAppContext(userId, fcmToken, ctx)
                .orElseThrow(() -> new IllegalStateException("device upsert returned no row"));
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<InAppNotification> inbox(UUID userId,
                                                                          org.springframework.data.domain.Pageable pageable) {
        return inbox(userId, "CUSTOMER", pageable);
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<InAppNotification> inbox(UUID userId, String appContext,
                                                                          org.springframework.data.domain.Pageable pageable) {
        return inbox.findByUserIdAndAppContextOrderByCreatedAtDesc(userId, appContext, pageable);
    }

    public InAppNotification markRead(UUID userId, UUID notificationId) {
        InAppNotification notification = inbox.findById(notificationId)
                .orElseThrow(() -> new kz.foodsave.shared.domain.exception.NotFoundException(
                        "Notification", notificationId.toString()));
        if (!notification.getUserId().equals(userId)) {
            throw new kz.foodsave.shared.domain.exception.FoodSaveException("FORBIDDEN", "Not your notification");
        }
        notification.markRead();
        return notification;
    }

    /** Marks every unread inbox entry for one app context as read in one query. */
    public int markAllRead(UUID userId, String appContext) {
        return inbox.markAllReadByUserIdAndAppContext(userId, appContext, Instant.now());
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId) {
        return unreadCount(userId, "CUSTOMER");
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId, String appContext) {
        return inbox.countByUserIdAndAppContextAndReadAtIsNull(userId, appContext);
    }

    /**
     * SMS-рассылка по шаблону. Для каждого получателя рендерится шаблон
     * (templateId + locale, channel=SMS) с его персональными params,
     * затем отправляется через SMS-канал. Возвращает агрегированный результат.
     *
     * Используется admin-рассылками (промо-кампании, важные уведомления).
     */
    public BroadcastResult broadcastSms(String templateId, String locale, List<SmsRecipient> recipients) {
        String loc = (locale == null || locale.isBlank()) ? DEFAULT_LOCALE : locale;
        NotificationTemplate tpl = templates
                .findByPk(new NotificationTemplate.Pk(templateId, loc, Channel.SMS.name()))
                .or(() -> templates.findByPk(
                        new NotificationTemplate.Pk(templateId, DEFAULT_LOCALE, Channel.SMS.name())))
                .orElse(null);
        if (tpl == null) {
            log.warn("SMS broadcast aborted: template {} {} SMS not found", templateId, loc);
            return new BroadcastResult(0, recipients.size(), "TEMPLATE_NOT_FOUND");
        }
        ChannelSender sender = senders.get(Channel.SMS);
        if (sender == null) {
            return new BroadcastResult(0, recipients.size(), "NO_SMS_SENDER");
        }

        int sent = 0, failed = 0;
        for (SmsRecipient r : recipients) {
            try {
                String body = TemplateRenderer.render(tpl.getBody(),
                        r.params() == null ? Map.of() : r.params());
                String msgId = sender.send(r.phone(), null, body);
                deliveryLog.save(new DeliveryLog(r.userId(), Channel.SMS, templateId,
                        r.phone(), DeliveryLog.Status.SENT, msgId, null));
                sent++;
            } catch (Exception e) {
                deliveryLog.save(new DeliveryLog(r.userId(), Channel.SMS, templateId,
                        r.phone(), DeliveryLog.Status.FAILED, null, e.getMessage()));
                failed++;
            }
        }
        log.info("SMS broadcast template={} sent={} failed={}", templateId, sent, failed);
        return new BroadcastResult(sent, failed, null);
    }

    public record SmsRecipient(UUID userId, String phone, Map<String, String> params) {}
    public record BroadcastResult(int sent, int failed, String error) {}

    public record Result(boolean success, String messageId, String error) {}
    public record BulkResult(int sent, int failed) {}
    public record FanoutResult(int inboxCount, int sent, int failed) {}
    public record DirectResult(UUID notificationId, boolean pushSent, int pushDevices, String note) {}
}
