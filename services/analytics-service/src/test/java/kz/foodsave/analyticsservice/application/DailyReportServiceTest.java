package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.AdminInboxRepository;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.CeoDashboard;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.TopPartner;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DailyReportServiceTest {

    private static final UUID TOP = UUID.fromString("3f2b6c1e-8a7d-4b2e-9c11-0a1b2c3d4e5f");
    private static final UUID BAD = UUID.fromString("9a2b6c1e-8a7d-4b2e-9c11-0a1b2c3d4e5f");
    private static final UUID OK = UUID.fromString("1a2b6c1e-8a7d-4b2e-9c11-0a1b2c3d4e5f");
    private static final LocalDate DAY = LocalDate.of(2026, 10, 28);

    @Mock private BiRepository bi;
    @Mock private AdminInboxRepository inbox;
    @Mock private PartnerNames names;
    @Mock private EventPublisher events;

    private DailyReportService service(String chats, String emails) {
        return new DailyReportService(bi, inbox, names, events, "https://admin.foodsave.kz", 3, chats, emails);
    }

    private static CeoDashboard dash(long orders, double gmv, double commission, double avg, long newBuyers,
                                     long activePartners, List<TopPartner> top) {
        return new CeoDashboard(0, 0, orders, gmv, commission, avg, newBuyers, 0, activePartners, 0, 0, top);
    }

    private void stubData() {
        // 28 октября по Алматы (UTC+5) — [27.10 19:00Z, 28.10 19:00Z); сравнение — 21 октября.
        Instant from = Instant.parse("2026-10-27T19:00:00Z");
        Instant to = Instant.parse("2026-10-28T19:00:00Z");
        Instant prevFrom = Instant.parse("2026-10-20T19:00:00Z");
        Instant prevTo = Instant.parse("2026-10-21T19:00:00Z");
        when(bi.ceoDashboard(to, from, to, null)).thenReturn(dash(20, 60_000, 9_000, 3_000, 4, 6,
                List.of(new TopPartner(TOP, 30_000, 10), new TopPartner(OK, 20_000, 7),
                        new TopPartner(BAD, 5_000, 2), new TopPartner(UUID.randomUUID(), 1_000, 1))));
        when(bi.ceoDashboard(prevTo, prevFrom, prevTo, null)).thenReturn(dash(16, 64_000, 9_000, 4_000, 2, 5, List.of()));
        when(bi.cancellationsByPartner(from, to)).thenReturn(List.of(
                new BiRepository.CancellationRow(BAD, 2, 1),
                new BiRepository.CancellationRow(OK, 1, 0)));
        when(names.resolve(any())).thenReturn(Map.of(TOP, "Кофейня", BAD, "Пекарня"));
        lenient().when(inbox.countByStatusAndEventType(anyString(), anyString())).thenReturn(0L);
        lenient().when(inbox.countByStatusAndEventType("OPEN", "PARTNER_PENDING_MODERATION")).thenReturn(2L);
        lenient().when(inbox.countByStatusAndSeverity(anyString(), anyString())).thenReturn(0L);
    }

    @Test void builds_yesterday_against_same_weekday_last_week() {
        stubData();
        DailyReport r = service("1", "").build(DAY);

        assertEquals(LocalDate.of(2026, 10, 21), r.compareDate());
        assertEquals(20, r.orders().value());
        assertEquals(25.0, r.orders().changePct(), 1e-9);
        assertEquals(-6.25, r.gmv().changePct(), 1e-9);
        assertEquals(9_000, r.platformRevenue().value());
        assertEquals(3, r.cancellations());
        assertEquals(1, r.noShows());
        // 20 заказов + 3 отмены + 1 неявка = 24 попытки
        assertEquals(12.5, r.cancellationSharePct(), 1e-9);
        assertEquals(4, r.newBuyers());
        assertEquals(6, r.activePartners());
        assertEquals(3, r.topPartners().size());
        assertEquals("Кофейня", r.topPartners().get(0).name());
        assertEquals("1a2b6c1e", r.topPartners().get(1).name()); // имени нет — короткий id
        assertEquals(1, r.problemPartners().size());
        assertEquals("Пекарня", r.problemPartners().get(0).name());
        assertEquals(2, r.queue().partnersToModerate());
    }

    @Test void send_publishes_rendered_report_to_notification_events() {
        stubData();
        var result = service("-100123", "team@foodsave.kz").send(DAY, "MANUAL", "admin-1");

        assertTrue(result.telegramConfigured());
        assertTrue(result.emailConfigured());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(events).publish(eq(RabbitExchanges.NOTIFICATION_EVENTS), eq(DailyReportService.ROUTING_KEY),
                payload.capture(), eq(DailyReportService.EVENT_TYPE));
        assertEquals("2026-10-28", payload.getValue().get("date"));
        assertEquals("FOODSAVE · отчёт за 28 октября", payload.getValue().get("subject"));
        assertTrue(payload.getValue().get("html").toString().startsWith("<b>FOODSAVE"));
        assertEquals("admin-1", payload.getValue().get("requestedBy"));
    }

    @Test void send_without_recipients_is_rejected() {
        var svc = service(" ", "");
        assertThrows(FoodSaveException.class, () -> svc.send(DAY, "MANUAL", null));
        verify(events, never()).publish(anyString(), anyString(), any(), anyString());
    }

    @Test void today_is_not_a_finished_day() {
        var svc = service("1", "");
        assertThrows(FoodSaveException.class, () -> svc.build(LocalDate.now(DailyReportService.KZ)));
    }
}
