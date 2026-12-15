package kz.foodsave.analyticsservice.application;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailyReportRendererTest {

    private static final UUID P1 = UUID.fromString("3f2b6c1e-8a7d-4b2e-9c11-0a1b2c3d4e5f");
    private static final UUID P2 = UUID.fromString("9a2b6c1e-8a7d-4b2e-9c11-0a1b2c3d4e5f");

    private static DailyReport report(DailyReport.Queue queue, List<DailyReport.PartnerProblem> problems) {
        return new DailyReport(
                LocalDate.of(2026, 10, 28), LocalDate.of(2026, 10, 21),
                DailyReport.Metric.of(42, 37),
                DailyReport.Metric.of(128_400, 132_000),
                DailyReport.Metric.of(19_260, 19_260),
                DailyReport.Metric.of(3057.14, 0),
                3, 6.666, 1, 2.222,
                9, 14,
                List.of(new DailyReport.PartnerLine(P1, "Кофе & <Хлеб>", 24_000, 8)),
                problems, 3, queue, "https://admin.foodsave.kz");
    }

    @Test void header_numbers_and_week_over_week_arrows() {
        var r = DailyReportRenderer.render(report(DailyReport.Queue.empty(), List.of()));
        assertEquals("FOODSAVE · отчёт за 28 октября", r.subject());
        assertTrue(r.text().startsWith("FOODSAVE · отчёт за 28 октября\n▲▼ — к ср, 21 октября"));
        assertTrue(r.text().contains("Заказы: 42 ▲ 14%"), r.text());
        assertTrue(r.text().contains("GMV: 128 400 ₸ ▼ 3%"), r.text());
        assertTrue(r.text().contains("Выручка платформы: 19 260 ₸ = 0%"), r.text());
        assertTrue(r.text().contains("Средний чек: 3 057 ₸ (неделю назад 0)"), r.text());
        assertTrue(r.text().contains("Отмены: 3 · 6,7%"), r.text());
        assertTrue(r.text().contains("Неявки: 1 · 2,2%"), r.text());
        assertTrue(r.text().contains("1. Кофе & <Хлеб> — 24 000 ₸ · 8 зак."), r.text());
        assertTrue(r.text().endsWith("Дашборд: https://admin.foodsave.kz"));
    }

    @Test void html_is_telegram_safe() {
        var r = DailyReportRenderer.render(report(DailyReport.Queue.empty(), List.of()));
        assertTrue(r.html().startsWith("<b>FOODSAVE · отчёт за 28 октября</b>\n"));
        assertTrue(r.html().contains("1. Кофе &amp; &lt;Хлеб&gt; — "), r.html());
        assertTrue(r.html().endsWith("<a href=\"https://admin.foodsave.kz\">Открыть дашборд</a>"));
        assertFalse(r.html().contains("<br"));
    }

    @Test void attention_block_absent_when_nothing_is_wrong() {
        var r = DailyReportRenderer.render(report(DailyReport.Queue.empty(), List.of()));
        assertFalse(r.text().contains("Требует внимания"));
    }

    @Test void attention_block_lists_only_non_zero_problems() {
        var queue = new DailyReport.Queue(2, 0, 1, 0, 0, 0);
        var problems = List.of(new DailyReport.PartnerProblem(P2, "Пекарня", 2, 2));
        var r = DailyReportRenderer.render(report(queue, problems));
        assertTrue(r.text().contains("Требует внимания\n• Пекарня: отмен 2, неявок 2\n"
                + "• Заведения на модерации: 2\n• Открытые споры: 1\n"), r.text());
        assertFalse(r.text().contains("Выплаты"));
        assertFalse(r.text().contains("Отзывы на модерации"));
        assertFalse(r.text().contains("Сигналы безопасности"));
        assertTrue(r.html().contains("<b>Требует внимания</b>"));
    }

    @Test void metric_change_is_null_without_baseline() {
        assertEquals(null, DailyReport.Metric.of(5, 0).changePct());
        assertEquals("", DailyReportRenderer.change(DailyReport.Metric.of(0, 0)));
        assertEquals(" ▼ 100%", DailyReportRenderer.change(DailyReport.Metric.of(0, 4)));
    }

    @Test void money_groups_thousands() {
        assertEquals("1 234 567 ₸", DailyReportRenderer.money(1_234_567.4));
        assertEquals("0 ₸", DailyReportRenderer.money(0));
        assertEquals("999 ₸", DailyReportRenderer.money(999));
    }
}
