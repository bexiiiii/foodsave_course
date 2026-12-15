package kz.foodsave.analyticsservice.application;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PushCampaignReportTest {

    private static final Instant T = Instant.parse("2026-11-12T06:30:00Z");

    private static PushCampaignRepository.Row row(String kind, String template, long sent, long opened, long orders,
                                                  long unsub, long held, long controlOrders) {
        return new PushCampaignRepository.Row(kind, template, null, template.toLowerCase(), null,
                sent, sent, opened, orders, unsub, held, controlOrders, T, T);
    }

    @Test
    void ratesPerLineAndTotals() {
        PushCampaignReport r = PushCampaignReport.of(T, T.plusSeconds(86400), List.of(
                row("TEMPLATE", "PEAK_DIGEST_LUNCH", 40, 10, 3, 1, 0, 0),
                row("BROADCAST", "BROADCAST", 20, 2, 0, 0, 0, 0)));

        assertEquals(60, r.sent());
        assertEquals(12, r.opened());
        assertEquals(3, r.orders24h());
        assertEquals(1, r.unsubscribed24h());
        assertEquals(20.0, r.openRate());
        assertEquals(5.0, r.orderRate());
        assertEquals(25.0, r.rows().get(0).openRate());
        assertEquals(7.5, r.rows().get(0).orderRate());
        assertEquals(2.5, r.rows().get(0).unsubscribeRate());
        assertEquals(10.0, r.rows().get(1).openRate());
    }

    @Test
    void controlGroupShowsWhatThePushAdded() {
        // 90 получили пуш — 9 заказов (10%); 10 в контрольной группе — 0,5 заказа на 10… берём 20/1.
        PushCampaignReport r = PushCampaignReport.of(T, T, List.of(
                row("TEMPLATE", "CART_REMINDER", 180, 60, 18, 0, 20, 1)));

        PushCampaignReport.Line line = r.rows().get(0);
        assertEquals(20, line.held());
        assertEquals(10.0, line.orderRate());
        assertEquals(5.0, line.controlOrderRate());
        assertEquals(5.0, line.orderLift());
        assertEquals(5.0, r.orderLift());
    }

    @Test
    void noControlGroupOrNothingSentMeansNoLift() {
        assertEquals(0.0, PushCampaignReport.lift(5, 100, 0, 0));
        assertEquals(0.0, PushCampaignReport.lift(0, 0, 1, 10));
        PushCampaignReport r = PushCampaignReport.of(T, T, List.of());
        assertEquals(0, r.openRate());
        assertEquals(0.0, PushCampaignReport.percent(5, 0));
    }
}
