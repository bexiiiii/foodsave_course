package kz.foodsave.analyticsservice.application;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * HTML-письмо ежедневного отчёта. Вёрстка таблицами и инлайн-стилями: так письмо
 * одинаково выглядит в Gmail, Outlook и почте на телефоне (они режут &lt;style&gt; и flex).
 * Telegram получает короткий текст из {@link DailyReportRenderer}, а почта — эту версию.
 */
final class DailyReportEmail {

    private static final String GREEN = "#2b7a4b";
    private static final String GREEN_SOFT = "#e8f5ec";
    private static final String RED = "#c0362c";
    private static final String AMBER_SOFT = "#fdf3e1";
    private static final String AMBER_TEXT = "#8a5a00";
    private static final String INK = "#111827";
    private static final String MUTED = "#6b7280";
    private static final String LINE = "#e5e7eb";
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("ru"));
    private static final String FONT = "-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif";

    private DailyReportEmail() {}

    static String render(DailyReport r, List<String> attention) {
        StringBuilder b = new StringBuilder(8_000);
        b.append("<!doctype html><html lang=\"ru\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(esc(DailyReportRenderer.subject(r.date()))).append("</title></head>")
                .append("<body style=\"margin:0;padding:0;background:#f3f4f6;\">")
                // Превью-строка в списке писем.
                .append("<div style=\"display:none;max-height:0;overflow:hidden;\">")
                .append(esc("Заказы " + DailyReportRenderer.count(r.orders().value()) + " · GMV "
                        + DailyReportRenderer.money(r.gmv().value()) + DailyReportRenderer.change(r.gmv())))
                .append("</div>")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#f3f4f6;\">")
                .append("<tr><td align=\"center\" style=\"padding:24px 12px;\">")
                .append("<table role=\"presentation\" width=\"600\" cellpadding=\"0\" cellspacing=\"0\" style=\"width:100%;max-width:600px;background:#ffffff;border:1px solid ")
                .append(LINE).append(";border-radius:12px;overflow:hidden;font-family:").append(FONT).append(";color:").append(INK).append(";\">");

        // Шапка.
        b.append("<tr><td style=\"background:").append(GREEN).append(";padding:20px 28px;\">")
                .append("<div style=\"font-size:13px;font-weight:700;letter-spacing:.08em;color:#ffffff;\">FOODSAVE</div>")
                .append("<div style=\"margin-top:6px;font-size:22px;font-weight:600;color:#ffffff;\">Отчёт за ")
                .append(esc(r.date().format(DAY_MONTH)))
                .append("</div>")
                .append("<div style=\"margin-top:4px;font-size:13px;color:#d6efe0;\">Изменения к ")
                .append(esc(DailyReportRenderer.weekday(r.compareDate()) + ", "
                        + r.compareDate().format(DAY_MONTH)))
                .append("</div></td></tr>");

        // Четыре главные цифры, 2×2.
        b.append("<tr><td style=\"padding:20px 20px 4px;\"><table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\">");
        b.append("<tr>");
        kpi(b, "Заказы", DailyReportRenderer.count(r.orders().value()), r.orders());
        kpi(b, "GMV", DailyReportRenderer.money(r.gmv().value()), r.gmv());
        b.append("</tr><tr>");
        kpi(b, "Выручка платформы", DailyReportRenderer.money(r.platformRevenue().value()), r.platformRevenue());
        kpi(b, "Средний чек", DailyReportRenderer.money(r.avgBasket().value()), r.avgBasket());
        b.append("</tr></table></td></tr>");

        // Вторичная строка.
        b.append("<tr><td style=\"padding:8px 28px 4px;\"><table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"border-top:1px solid ")
                .append(LINE).append(";\"><tr>");
        small(b, "Отмены", r.cancellations() + " · " + DailyReportRenderer.pct(r.cancellationSharePct()), r.cancellations() > 0);
        small(b, "Неявки", r.noShows() + " · " + DailyReportRenderer.pct(r.noShowSharePct()), r.noShows() > 0);
        small(b, "Новые покупатели", Long.toString(r.newBuyers()), false);
        small(b, "Активные заведения", Long.toString(r.activePartners()), false);
        b.append("</tr></table></td></tr>");

        // Топ заведений.
        if (!r.topPartners().isEmpty()) {
            b.append("<tr><td style=\"padding:16px 28px 0;\">")
                    .append("<div style=\"font-size:15px;font-weight:600;margin-bottom:8px;\">Лучшие заведения по GMV</div>")
                    .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"font-size:14px;\">");
            int i = 1;
            for (DailyReport.PartnerLine p : r.topPartners()) {
                b.append("<tr><td style=\"padding:8px 0;border-top:1px solid ").append(LINE).append(";color:").append(MUTED).append(";width:24px;\">")
                        .append(i++).append("</td>")
                        .append("<td style=\"padding:8px 0;border-top:1px solid ").append(LINE).append(";\">").append(esc(p.name())).append("</td>")
                        .append("<td style=\"padding:8px 0;border-top:1px solid ").append(LINE).append(";color:").append(MUTED).append(";text-align:right;white-space:nowrap;\">")
                        .append(p.orders()).append(" зак.</td>")
                        .append("<td style=\"padding:8px 0 8px 16px;border-top:1px solid ").append(LINE).append(";font-weight:600;text-align:right;white-space:nowrap;\">")
                        .append(esc(DailyReportRenderer.money(p.gmv()))).append("</td></tr>");
            }
            b.append("</table></td></tr>");
        }

        // Требует внимания — только если есть что.
        if (!attention.isEmpty()) {
            b.append("<tr><td style=\"padding:20px 28px 0;\"><table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:")
                    .append(AMBER_SOFT).append(";border-radius:8px;\"><tr><td style=\"padding:14px 16px;\">")
                    .append("<div style=\"font-size:14px;font-weight:600;color:").append(AMBER_TEXT).append(";margin-bottom:6px;\">Требует внимания</div>");
            for (String line : attention) {
                String clean = line.startsWith("• ") ? line.substring(2) : line;
                b.append("<div style=\"font-size:14px;line-height:1.6;color:").append(INK).append(";\">")
                        .append(esc(clean)).append("</div>");
            }
            b.append("</td></tr></table></td></tr>");
        }

        // Кнопка.
        if (r.dashboardUrl() != null && !r.dashboardUrl().isBlank()) {
            b.append("<tr><td style=\"padding:24px 28px 8px;\">")
                    .append("<a href=\"").append(esc(r.dashboardUrl())).append("\" style=\"display:inline-block;background:")
                    .append(GREEN).append(";color:#ffffff;text-decoration:none;font-weight:600;font-size:14px;padding:11px 20px;border-radius:8px;\">Открыть дашборд</a>")
                    .append("</td></tr>");
        }

        b.append("<tr><td style=\"padding:16px 28px 24px;font-size:12px;color:").append(MUTED).append(";\">")
                .append("Отчёт собирается автоматически каждое утро. Цифры за сутки по времени Алматы.")
                .append("</td></tr>");

        b.append("</table></td></tr></table></body></html>");
        return b.toString();
    }

    private static void kpi(StringBuilder b, String label, String value, DailyReport.Metric m) {
        String change = DailyReportRenderer.change(m).trim();
        String color = change.startsWith("▲") ? GREEN : change.startsWith("▼") ? RED : MUTED;
        String bg = change.startsWith("▲") ? GREEN_SOFT : change.startsWith("▼") ? "#fdecea" : "#f3f4f6";
        b.append("<td width=\"50%\" style=\"padding:8px;vertical-align:top;\">")
                .append("<div style=\"border:1px solid ").append(LINE).append(";border-radius:10px;padding:14px 16px;\">")
                .append("<div style=\"font-size:13px;color:").append(MUTED).append(";\">").append(esc(label)).append("</div>")
                .append("<div style=\"margin-top:4px;font-size:24px;font-weight:600;white-space:nowrap;\">").append(esc(value)).append("</div>");
        if (!change.isEmpty()) {
            b.append("<div style=\"margin-top:6px;\"><span style=\"display:inline-block;font-size:12px;font-weight:600;color:")
                    .append(color).append(";background:").append(bg).append(";border-radius:4px;padding:2px 6px;\">")
                    .append(esc(change)).append("</span></div>");
        }
        b.append("</div></td>");
    }

    private static void small(StringBuilder b, String label, String value, boolean warn) {
        b.append("<td style=\"padding:12px 4px 0;vertical-align:top;\">")
                .append("<div style=\"font-size:12px;color:").append(MUTED).append(";\">").append(esc(label)).append("</div>")
                .append("<div style=\"margin-top:2px;font-size:15px;font-weight:600;color:").append(warn ? RED : INK).append(";white-space:nowrap;\">")
                .append(esc(value)).append("</div></td>");
    }

    private static String esc(String s) {
        return DailyReportRenderer.escape(s);
    }
}
