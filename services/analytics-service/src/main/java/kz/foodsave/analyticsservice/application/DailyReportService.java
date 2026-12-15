package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.AdminInboxItem;
import kz.foodsave.analyticsservice.domain.AdminInboxRepository;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.CeoDashboard;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Ежедневный отчёт команде FOODSAVE: собирает цифры за день из тех же запросов,
 * что экран CEO и дашборд админки, и отдаёт notification-service событием
 * {@value #ROUTING_KEY} в {@code notification.events} — тем же путём, каким
 * analytics уже передаёт туда reactivation-триггеры. Доставкой в Telegram и
 * на почту занимается notification-service.
 */
@Service
public class DailyReportService {

    private static final Logger log = LoggerFactory.getLogger(DailyReportService.class);
    public static final ZoneId KZ = ZoneId.of("Asia/Almaty");

    /** Ключ маршрутизации в notification.events; та же строка объявлена в notification-service. */
    public static final String ROUTING_KEY = "admin.daily.report";
    public static final String EVENT_TYPE = "ADMIN_DAILY_REPORT";

    private final BiRepository bi;
    private final AdminInboxRepository inbox;
    private final PartnerNames partnerNames;
    private final EventPublisher events;
    private final String dashboardUrl;
    private final int problemThreshold;
    private final String telegramChatIds;
    private final String emails;

    public DailyReportService(BiRepository bi,
                              AdminInboxRepository inbox,
                              PartnerNames partnerNames,
                              EventPublisher events,
                              @Value("${foodsave.reports.daily.dashboard-url:https://admin.foodsave.kz}") String dashboardUrl,
                              @Value("${foodsave.reports.daily.problem-threshold:3}") int problemThreshold,
                              @Value("${foodsave.reports.daily.telegram-chat-ids:}") String telegramChatIds,
                              @Value("${foodsave.reports.daily.emails:}") String emails) {
        this.bi = bi;
        this.inbox = inbox;
        this.partnerNames = partnerNames;
        this.events = events;
        this.dashboardUrl = dashboardUrl;
        this.problemThreshold = Math.max(1, problemThreshold);
        this.telegramChatIds = telegramChatIds == null ? "" : telegramChatIds;
        this.emails = emails == null ? "" : emails;
    }

    public record Preview(DailyReport report, String subject, String text, String html, String emailHtml) {}

    public record SendResult(LocalDate date, boolean published, boolean telegramConfigured,
                             boolean emailConfigured) {}

    /** Вчера по Алматы — день, за который отчёт уходит в 09:00. */
    public static LocalDate yesterday() {
        return LocalDate.now(KZ).minusDays(1);
    }

    /** Есть ли куда слать: без получателей джоб молчит. */
    public boolean recipientsConfigured() {
        return !telegramChatIds.isBlank() || !emails.isBlank();
    }

    public Preview preview(LocalDate date) {
        DailyReport report = build(date);
        DailyReportRenderer.Rendered r = DailyReportRenderer.render(report);
        return new Preview(report, r.subject(), r.text(), r.html(), r.emailHtml());
    }

    /**
     * Собрать и отдать в notification-service.
     *
     * @param trigger SCHEDULED / MANUAL — для логов на стороне доставки
     * @param actor   keycloak id админа для ручной отправки, null для джоба
     */
    public SendResult send(LocalDate date, String trigger, String actor) {
        if (!recipientsConfigured()) {
            throw new FoodSaveException("DAILY_REPORT_NOT_CONFIGURED",
                    "Получатели отчёта не настроены: DAILY_REPORT_TELEGRAM_CHAT_IDS / DAILY_REPORT_EMAILS");
        }
        Preview p = preview(date);
        Map<String, Object> payload = new HashMap<>();
        payload.put("date", date.toString());
        payload.put("subject", p.subject());
        payload.put("text", p.text());
        payload.put("html", p.html());
        payload.put("emailHtml", p.emailHtml());
        payload.put("dashboardUrl", dashboardUrl);
        payload.put("trigger", trigger);
        if (actor != null) payload.put("requestedBy", actor);
        events.publish(RabbitExchanges.NOTIFICATION_EVENTS, ROUTING_KEY, payload, EVENT_TYPE);
        log.info("daily report {} published ({}{})", date, trigger, actor == null ? "" : " by " + actor);
        return new SendResult(date, true, !telegramChatIds.isBlank(), !emails.isBlank());
    }

    /** Цифры за {@code date}: окно [00:00, 24:00) по Алматы против того же дня неделей раньше. */
    public DailyReport build(LocalDate date) {
        if (date == null) throw new FoodSaveException("BAD_REQUEST", "date is required");
        if (!date.isBefore(LocalDate.now(KZ))) {
            throw new FoodSaveException("BAD_REQUEST", "Отчёт строится только за завершённый день (не позже вчера)");
        }
        LocalDate compare = date.minusWeeks(1);
        Instant from = date.atStartOfDay(KZ).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(KZ).toInstant();
        Instant prevFrom = compare.atStartOfDay(KZ).toInstant();
        Instant prevTo = compare.plusDays(1).atStartOfDay(KZ).toInstant();

        // todayStart = конец окна: блок «сегодня» экрана CEO здесь не нужен, пусть считает пустой хвост.
        CeoDashboard cur = bi.ceoDashboard(to, from, to, null);
        CeoDashboard prev = bi.ceoDashboard(prevTo, prevFrom, prevTo, null);
        List<BiRepository.CancellationRow> cancellations = bi.cancellationsByPartner(from, to);

        long cancelled = cancellations.stream().mapToLong(BiRepository.CancellationRow::cancelled).sum();
        long noShows = cancellations.stream().mapToLong(BiRepository.CancellationRow::noShows).sum();
        long attempts = cur.ordersPeriod() + cancelled + noShows;

        var top = cur.topPartners().stream().limit(3).toList();
        var problems = cancellations.stream()
                .filter(c -> c.total() >= problemThreshold)
                .sorted(Comparator.comparingLong(BiRepository.CancellationRow::total).reversed())
                .limit(10)
                .toList();

        Set<UUID> ids = new LinkedHashSet<>();
        top.forEach(t -> ids.add(t.partnerId()));
        problems.forEach(p -> ids.add(p.partnerId()));
        Map<UUID, String> names = ids.isEmpty() ? Map.of() : partnerNames.resolve(ids);

        List<DailyReport.PartnerLine> topLines = new ArrayList<>(top.size());
        for (var t : top) {
            topLines.add(new DailyReport.PartnerLine(t.partnerId(), nameOf(names, t.partnerId()), t.gmv(), t.orders()));
        }
        List<DailyReport.PartnerProblem> problemLines = new ArrayList<>(problems.size());
        for (var c : problems) {
            problemLines.add(new DailyReport.PartnerProblem(c.partnerId(), nameOf(names, c.partnerId()),
                    c.cancelled(), c.noShows()));
        }

        return new DailyReport(
                date, compare,
                DailyReport.Metric.of(cur.ordersPeriod(), prev.ordersPeriod()),
                DailyReport.Metric.of(cur.gmvPeriod(), prev.gmvPeriod()),
                DailyReport.Metric.of(cur.commissionPeriod(), prev.commissionPeriod()),
                DailyReport.Metric.of(cur.avgBasket(), prev.avgBasket()),
                cancelled, share(cancelled, attempts),
                noShows, share(noShows, attempts),
                cur.newBuyers(), cur.activePartners(),
                topLines, problemLines, problemThreshold,
                queue(), dashboardUrl);
    }

    /** Те же счётчики открытых очередей, что в GET /api/v1/admin/dashboard (pendingQueue). */
    private DailyReport.Queue queue() {
        try {
            String open = AdminInboxItem.Status.OPEN.name();
            return new DailyReport.Queue(
                    inbox.countByStatusAndEventType(open, "PARTNER_PENDING_MODERATION"),
                    inbox.countByStatusAndEventType(open, "PAYOUT_REQUESTED"),
                    inbox.countByStatusAndEventType(open, "DISPUTE_OPEN"),
                    inbox.countByStatusAndEventType(open, "REVIEW_FLAGGED"),
                    inbox.countByStatusAndEventType(open, "SECURITY_ALERT"),
                    inbox.countByStatusAndSeverity(open, AdminInboxItem.Severity.CRITICAL.name()));
        } catch (Exception e) {
            log.warn("daily report: inbox counters unavailable: {}", e.getMessage());
            return DailyReport.Queue.empty();
        }
    }

    static double share(long part, long total) {
        return total == 0 ? 0.0 : (double) part / total * 100.0;
    }

    private static String nameOf(Map<UUID, String> names, UUID id) {
        String n = names.get(id);
        return n != null ? n : PartnerNames.shortId(id);
    }
}
