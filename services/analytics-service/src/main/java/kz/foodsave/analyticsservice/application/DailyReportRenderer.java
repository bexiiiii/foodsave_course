package kz.foodsave.analyticsservice.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Текст ежедневного отчёта: компактно, по-русски, без эмодзи.
 *
 * <p>Две формы одного текста: {@code html} — подмножество HTML, которое понимает
 * Telegram Bot API (parse_mode=HTML: только &lt;b&gt; и &lt;a&gt;, переносы — \n),
 * его же notification-service кладёт в письмо, заменив \n на &lt;br&gt;;
 * {@code text} — то же без разметки, для превью в админке и логов.</p>
 */
public final class DailyReportRenderer {

    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMMM", RU);
    private static final String[] WEEKDAY_SHORT = {"пн", "вт", "ср", "чт", "пт", "сб", "вс"};
    private static final char NBSP = ' ';

    /** html — короткий Telegram-HTML; emailHtml — свёрстанное письмо ({@link DailyReportEmail}). */
    public record Rendered(String subject, String text, String html, String emailHtml) {}

    private DailyReportRenderer() {}

    public static String subject(LocalDate date) {
        return "FOODSAVE · отчёт за " + date.format(DAY_MONTH);
    }

    public static Rendered render(DailyReport r) {
        Out out = new Out();
        out.bold(subject(r.date()));
        out.line("▲▼ — к " + weekday(r.compareDate()) + ", " + r.compareDate().format(DAY_MONTH));
        out.blank();

        out.line("Заказы: " + count(r.orders().value()) + change(r.orders()));
        out.line("GMV: " + money(r.gmv().value()) + change(r.gmv()));
        out.line("Выручка платформы: " + money(r.platformRevenue().value()) + change(r.platformRevenue()));
        out.line("Средний чек: " + money(r.avgBasket().value()) + change(r.avgBasket()));
        out.line("Отмены: " + r.cancellations() + " · " + pct(r.cancellationSharePct()));
        out.line("Неявки: " + r.noShows() + " · " + pct(r.noShowSharePct()));
        out.line("Новые покупатели: " + r.newBuyers());
        out.line("Активные заведения: " + r.activePartners());

        if (!r.topPartners().isEmpty()) {
            out.blank();
            out.bold("Топ заведений по GMV");
            int i = 1;
            for (DailyReport.PartnerLine p : r.topPartners()) {
                out.line(i++ + ". " + p.name() + " — " + money(p.gmv()) + " · " + p.orders() + " зак.");
            }
        }

        List<String> attention = attention(r);
        if (!attention.isEmpty()) {
            out.blank();
            out.bold("Требует внимания");
            for (String line : attention) out.line(line);
        }

        if (r.dashboardUrl() != null && !r.dashboardUrl().isBlank()) {
            out.blank();
            out.html.append("<a href=\"").append(escape(r.dashboardUrl())).append("\">Открыть дашборд</a>\n");
            out.text.append("Дашборд: ").append(r.dashboardUrl()).append('\n');
        }
        return new Rendered(subject(r.date()), out.text.toString().stripTrailing(),
                out.html.toString().stripTrailing(), DailyReportEmail.render(r, attention));
    }

    /** Только ненулевые проблемы — пустой блок «Требует внимания» не печатается вовсе. */
    private static List<String> attention(DailyReport r) {
        List<String> out = new ArrayList<>();
        for (DailyReport.PartnerProblem p : r.problemPartners()) {
            out.add("• " + p.name() + ": отмен " + p.cancellations() + ", неявок " + p.noShows());
        }
        DailyReport.Queue q = r.queue();
        if (q != null) {
            addIf(out, "Заведения на модерации", q.partnersToModerate());
            addIf(out, "Выплаты к одобрению", q.payoutsToApprove());
            addIf(out, "Открытые споры", q.disputes());
            addIf(out, "Отзывы на модерации", q.reviewsToModerate());
            if (q.securityAlerts() > 0) {
                out.add("• Сигналы безопасности: " + q.securityAlerts()
                        + (q.criticalAlerts() > 0 ? " (критичных во входящих: " + q.criticalAlerts() + ")" : ""));
            } else if (q.criticalAlerts() > 0) {
                out.add("• Критичные во входящих: " + q.criticalAlerts());
            }
        }
        return out;
    }

    private static void addIf(List<String> out, String label, long n) {
        if (n > 0) out.add("• " + label + ": " + n);
    }

    // ─────────────────────────── форматирование ───────────────────────────

    static String weekday(LocalDate d) {
        return WEEKDAY_SHORT[d.getDayOfWeek().getValue() - 1];
    }

    /** «▲ 12%», «▼ 3%», «= 0%»; неделю назад был 0 — «(неделю назад 0)». */
    static String change(DailyReport.Metric m) {
        if (m.changePct() == null) {
            return m.value() == 0 ? "" : " (неделю назад 0)";
        }
        long rounded = Math.round(m.changePct());
        if (rounded > 0) return " ▲ " + rounded + "%";
        if (rounded < 0) return " ▼ " + Math.abs(rounded) + "%";
        return " = 0%";
    }

    /** «128 400 ₸» — целые тенге, тысячи через неразрывный пробел. */
    static String money(double amount) {
        return group(BigDecimal.valueOf(amount).setScale(0, RoundingMode.HALF_UP).longValue()) + NBSP + "₸";
    }

    static String count(double n) {
        return group(Math.round(n));
    }

    /** «6,7%». */
    static String pct(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).toPlainString().replace('.', ',') + "%";
    }

    private static String group(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) b.append(NBSP);
            b.append(s.charAt(i));
        }
        return (n < 0 ? "-" : "") + b;
    }

    /** Telegram HTML: экранировать нужно только &, <, > (и кавычки внутри атрибутов). */
    static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** Пишет одну и ту же строку в текст и в HTML (экранируя её — в строках бывают названия заведений). */
    private static final class Out {
        final StringBuilder text = new StringBuilder();
        final StringBuilder html = new StringBuilder();

        void line(String plain) {
            text.append(plain).append('\n');
            html.append(escape(plain)).append('\n');
        }

        void bold(String plain) {
            text.append(plain).append('\n');
            html.append("<b>").append(escape(plain)).append("</b>\n");
        }

        void blank() {
            text.append('\n');
            html.append('\n');
        }

    }
}
