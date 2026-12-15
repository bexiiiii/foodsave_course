package kz.foodsave.analyticsservice.application;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MarketingTriggerJobTest {

    private static final UUID CUSTOMER = UUID.fromString("22222222-0000-0000-0000-000000000002");
    private static final UUID BOX = UUID.fromString("00000000-0000-0000-0002-000000000042");
    private static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0001-000000000007");
    private static final UUID ORDER = UUID.fromString("99999999-0000-0000-0000-000000000009");

    private final MarketingTriggerRepository repo = mock(MarketingTriggerRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final MarketingTriggerJob job = new MarketingTriggerJob(repo, rabbit, true);

    @SuppressWarnings("unchecked")
    private Map<String, Object> published() {
        ArgumentCaptor<Object> message = ArgumentCaptor.forClass(Object.class);
        verify(rabbit).convertAndSend(anyString(), eq(MarketingTriggerJob.ROUTING), message.capture());
        return (Map<String, Object>) ((FoodSaveEvent<Object>) message.getValue()).payload();
    }

    @Test
    void cartIsAbandonedBetweenTwentyAndThirtyFiveMinutes() {
        when(repo.abandonedCarts(any(), any())).thenReturn(List.of(new MarketingTriggerRepository.Cart(CUSTOMER, BOX)));

        job.abandonedCarts();

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(repo).abandonedCarts(from.capture(), to.capture());
        assertEquals(Duration.ofMinutes(15), Duration.between(from.getValue(), to.getValue()));
        Duration youngest = Duration.between(to.getValue(), Instant.now());
        assertTrue(youngest.compareTo(Duration.ofMinutes(20)) >= 0 && youngest.compareTo(Duration.ofMinutes(21)) < 0);

        Map<String, Object> p = published();
        assertEquals("CART_ABANDONED", p.get("type"));
        assertEquals(CUSTOMER.toString(), p.get("customerId"));
        assertEquals(BOX.toString(), p.get("boxId"));
    }

    @Test
    void reviewIsAskedAnHourAfterPickup() {
        when(repo.completedBetween(any(), any()))
                .thenReturn(List.of(new MarketingTriggerRepository.PastOrder(ORDER, CUSTOMER, BOX, PARTNER)));

        job.reviewRequests();

        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(repo).completedBetween(any(), to.capture());
        assertTrue(Duration.between(to.getValue(), Instant.now()).compareTo(Duration.ofMinutes(60)) >= 0);
        Map<String, Object> p = published();
        assertEquals("REVIEW_REQUEST", p.get("type"));
        assertEquals(ORDER.toString(), p.get("orderId"));
        assertEquals(PARTNER.toString(), p.get("partnerId"));
    }

    @Test
    void reorderLooksAtOrdersTwoToThreeDaysOld() {
        when(repo.completedWithoutRepeat(any(), any()))
                .thenReturn(List.of(new MarketingTriggerRepository.PastOrder(ORDER, CUSTOMER, BOX, PARTNER)));

        job.reorders();

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(repo).completedWithoutRepeat(from.capture(), to.capture());
        assertEquals(Duration.ofHours(24), Duration.between(from.getValue(), to.getValue()));
        assertTrue(Duration.between(to.getValue(), Instant.now()).compareTo(Duration.ofHours(48)) >= 0);
        assertEquals("REORDER", published().get("type"));
    }

    @Test
    void habitDigestGoesFortyFiveMinutesBeforeTheUsualHour() {
        ZonedDateTime quarterPastFive = ZonedDateTime.of(2026, 11, 12, 17, 15, 0, 0, ZoneId.of("Asia/Almaty"));
        assertEquals(18, MarketingTriggerJob.habitHourFor(quarterPastFive));
        assertEquals(0, MarketingTriggerJob.habitHourFor(quarterPastFive.withHour(23)));

        when(repo.customersWithHabitHour(anyInt(), any(), anyInt())).thenReturn(List.of(CUSTOMER, UUID.randomUUID()));
        job.habitHour();
        verify(repo).customersWithHabitHour(anyInt(), any(), eq(3));
        verify(rabbit, times(2)).convertAndSend(anyString(), eq(MarketingTriggerJob.ROUTING), any(Object.class));
    }

    @Test
    void killSwitchStopsEveryTrigger() {
        MarketingTriggerJob off = new MarketingTriggerJob(repo, rabbit, false);
        off.abandonedCarts();
        off.reviewRequests();
        off.reorders();
        off.habitHour();
        verify(repo, never()).abandonedCarts(any(), any());
        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class));
    }

    @Test
    void payloadCarriesOnlyWhatIsKnown() {
        Map<String, Object> p = MarketingTriggerJob.payload("HABIT_HOUR", CUSTOMER, null, null, null);
        assertEquals(CUSTOMER.toString(), p.get("customerId"));
        assertFalse(p.containsKey("boxId"));
        assertFalse(p.containsKey("orderId"));
    }
}
