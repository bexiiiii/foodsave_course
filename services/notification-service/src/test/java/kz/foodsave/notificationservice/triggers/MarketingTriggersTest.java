package kz.foodsave.notificationservice.triggers;

import kz.foodsave.notificationservice.application.MarketingGuard;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.application.PartnerExposureRestrictions;
import kz.foodsave.notificationservice.domain.Channel;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.notificationservice.peak.PeakDigestClients;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Условия каждого триггера: когда пуш уходит и когда — нет. */
class MarketingTriggersTest {

    private static final UUID USER = UUID.fromString("22222222-0000-0000-0000-000000000002");
    private static final String ORDER = "99999999-0000-0000-0000-000000000009";
    private static final String PARTNER = "00000000-0000-0000-0001-000000000007";
    private static final String BOX = "00000000-0000-0000-0002-000000000042";
    private static final String OTHER_BOX = "00000000-0000-0000-0002-000000000043";
    private static final NotificationService.Result OK = new NotificationService.Result(true, null, null);

    private NotificationService notifications;
    private NeighbourClients neighbours;
    private PeakDigestClients clients;
    private PartnerExposureRestrictions exposure;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private MarketingTriggers triggers;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        notifications = mock(NotificationService.class);
        neighbours = mock(NeighbourClients.class);
        clients = mock(PeakDigestClients.class);
        exposure = mock(PartnerExposureRestrictions.class);
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(notifications.customerLocale(USER)).thenReturn("ru");
        when(notifications.send(any(), any(), anyString(), anyMap(), any(), any(), anyString(), anyBoolean()))
                .thenReturn(OK);
        when(clients.orderHistory(any())).thenReturn(Map.of());
        prefs(true, true, true);
        triggers = new MarketingTriggers(notifications, neighbours, clients, exposure, redis);
    }

    private void prefs(boolean push, boolean promo, boolean nearby) {
        UserPreferencesResponse p = UserPreferencesResponse.newBuilder().setKeycloakId(USER.toString())
                .setPush(push).setGeoPush(nearby).setTypeSettings(true).setPromoPush(promo).setFavoritesPush(true).build();
        when(neighbours.marketingRecipient(USER)).thenReturn(new NeighbourClients.Recipient(USER, Optional.of(p)));
    }

    private void live(LiveOffer... offers) {
        when(neighbours.liveOffers()).thenReturn(List.of(offers));
    }

    /** Бокс в продаже: окно выдачи заканчивается через {@code minutes} минут от настоящего времени. */
    private static LiveOffer offer(String box, String partner, int left, int minutes) {
        long end = Instant.now().getEpochSecond() + minutes * 60L;
        return OfferPickerTest.offer(box, partner, 126000, 300000, left, 0, 51.128, 71.43).toBuilder()
                .setPickupWindowEnd(com.google.protobuf.Timestamp.newBuilder().setSeconds(end)).build();
    }

    private void verifySent(String template, String link) {
        verify(notifications).send(eq(Channel.PUSH), eq(USER), eq(template), anyMap(), eq("ru"), eq(null),
                eq(link), eq(true));
    }

    private void verifyNothingSent() {
        verify(notifications, never()).send(any(), any(), anyString(), anyMap(), any(), any(), anyString(), anyBoolean());
    }

    // ── брошенная корзина ──

    @Test
    void cartReminderNamesTheBoxAndHowManyAreLeft() {
        live(offer(BOX, PARTNER, 2, 180));

        assertEquals(MarketingTriggers.SENT, triggers.cartAbandoned(USER, BOX));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(notifications).send(eq(Channel.PUSH), eq(USER), eq("CART_REMINDER"), params.capture(), eq("ru"),
                eq(null), eq("foodsave://box/" + BOX + "?campaign=cart_reminder"), eq(true));
        assertEquals("2", params.getValue().get("left"));
        assertEquals("1 260", params.getValue().get("price"));
    }

    @Test
    void noCartReminderWhenTheBoxIsSoldOutOrTheWindowIsOver() {
        live(offer(BOX, PARTNER, 0, 180));
        assertEquals(MarketingTriggers.NO_OFFER, triggers.cartAbandoned(USER, BOX));
        live(offer(BOX, PARTNER, 3, 20));
        assertEquals(MarketingTriggers.NO_OFFER, triggers.cartAbandoned(USER, BOX));
        live();
        assertEquals(MarketingTriggers.NO_OFFER, triggers.cartAbandoned(USER, BOX));
        verifyNothingSent();
    }

    @Test
    void oneCartReminderADay() {
        live(offer(BOX, PARTNER, 2, 180));
        when(ops.setIfAbsent(eq("notify:cart:" + USER), anyString(), any(Duration.class))).thenReturn(false);
        assertEquals(MarketingTriggers.ALREADY, triggers.cartAbandoned(USER, BOX));
        verifyNothingSent();
    }

    @Test
    void switchedOffPromoMeansNoCartReviewReorderOrReactivation() {
        prefs(true, false, true);
        live(offer(BOX, PARTNER, 2, 180));
        assertEquals(MarketingTriggers.NOT_ALLOWED, triggers.cartAbandoned(USER, BOX));
        assertEquals(MarketingTriggers.NOT_ALLOWED, triggers.reviewRequest(USER, ORDER, BOX, PARTNER));
        assertEquals(MarketingTriggers.NOT_ALLOWED, triggers.reorder(USER, ORDER, BOX, PARTNER));
        assertEquals(MarketingTriggers.NOT_ALLOWED, triggers.reactivation("DAY7_NO_REPEAT", USER));
        verifyNothingSent();
    }

    // ── после выдачи ──

    @Test
    void reviewRequestOpensTheOrderOncePerOrder() {
        when(clients.boxTitle(BOX)).thenReturn(Optional.of("Плов-бокс"));
        when(neighbours.partnerName(PARTNER)).thenReturn("Navat");

        assertEquals(MarketingTriggers.SENT, triggers.reviewRequest(USER, ORDER, BOX, PARTNER));

        verifySent("REVIEW_REQUEST", "foodsave://orders/" + ORDER + "?campaign=review_request");
        verify(ops).setIfAbsent(eq("notify:review:" + ORDER), anyString(), any(Duration.class));
    }

    @Test
    void reorderOffersTheSameBoxOrAnotherOneFromTheVenue() {
        live(offer(BOX, PARTNER, 2, 180), offer(OTHER_BOX, PARTNER, 2, 180));
        assertEquals(MarketingTriggers.SENT, triggers.reorder(USER, ORDER, BOX, PARTNER));
        verifySent("REORDER_SUGGESTION", "foodsave://box/" + BOX + "?campaign=reorder");
    }

    @Test
    void reorderFallsBackToAnotherBoxOfTheVenue() {
        live(offer(OTHER_BOX, PARTNER, 2, 180));
        assertEquals(MarketingTriggers.SENT, triggers.reorder(USER, ORDER, BOX, PARTNER));
        verifySent("REORDER_SUGGESTION", "foodsave://box/" + OTHER_BOX + "?campaign=reorder");
    }

    @Test
    void noReorderPushWhenTheVenueHasNothingOnSale() {
        live(offer(OTHER_BOX, "00000000-0000-0000-0001-000000000099", 2, 180));
        assertEquals(MarketingTriggers.NO_OFFER, triggers.reorder(USER, ORDER, BOX, PARTNER));
        verifyNothingSent();
        verify(ops, never()).setIfAbsent(eq("notify:reorder:" + ORDER), anyString(), any(Duration.class));
    }

    // ── возврат ──

    @Test
    void reactivationNamesAConcreteBox() {
        live(offer(BOX, PARTNER, 2, 180));
        assertEquals(MarketingTriggers.SENT, triggers.reactivation("DAY14_NO_REPEAT", USER));
        verifySent("DAY14_NO_REPEAT", "foodsave://box/" + BOX + "?campaign=day14_no_repeat");
    }

    @Test
    void reactivationWaitsForADayWithABoxToOffer() {
        live();
        assertEquals(MarketingTriggers.NO_OFFER, triggers.reactivation("DAY30_DORMANT", USER));
        verifyNothingSent();
        verify(ops, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void dayZeroKeepsItsGeneralTextAndNeedsNoBox() {
        live();
        assertEquals(MarketingTriggers.SENT, triggers.reactivation("DAY0_NO_PURCHASE", USER));
        verify(notifications).send(eq(Channel.PUSH), eq(USER), eq("DAY0_NO_PURCHASE"), anyMap(), eq(null), eq(null),
                eq("foodsave://home?campaign=day0_no_purchase"), eq(true));
    }

    @Test
    void suppressedPushIsRetriedByTheNextEvent() {
        live(offer(BOX, PARTNER, 2, 180));
        when(notifications.send(any(), any(), anyString(), anyMap(), any(), any(), anyString(), anyBoolean()))
                .thenReturn(new NotificationService.Result(true, null, MarketingGuard.DAILY_CAP_REASON));

        assertEquals(MarketingGuard.DAILY_CAP_REASON, triggers.reactivation("DAY7_NO_REPEAT", USER));

        verify(redis).delete("notify:reactivation:DAY7_NO_REPEAT:" + USER);
    }

    @Test
    void controlGroupOutcomeIsFinal() {
        live(offer(BOX, PARTNER, 2, 180));
        when(notifications.send(any(), any(), anyString(), anyMap(), any(), any(), anyString(), anyBoolean()))
                .thenReturn(new NotificationService.Result(true, null, MarketingGuard.CONTROL_GROUP));

        assertEquals(MarketingGuard.CONTROL_GROUP, triggers.reactivation("DAY7_NO_REPEAT", USER));

        verify(redis, never()).delete(anyString());
    }

    // ── привычный час ──

    @Test
    void habitHourDigestNeedsTheNearbySwitchAndABox() {
        live(offer(BOX, PARTNER, 2, 180));
        assertEquals(MarketingTriggers.SENT, triggers.habitHour(USER));
        verifySent("PEAK_DIGEST_HABIT", "foodsave://box/" + BOX + "?campaign=habit_hour");

        prefs(true, true, false);
        assertEquals(MarketingTriggers.NOT_ALLOWED, triggers.habitHour(USER));
    }

    @Test
    void eventsAreRoutedByType() {
        live(offer(BOX, PARTNER, 2, 180));
        assertEquals(MarketingTriggers.SENT, triggers.handle("CART_ABANDONED",
                Map.of("customerId", USER.toString(), "boxId", BOX)));
        assertTrue(triggers.handle("SOMETHING_ELSE", Map.of("customerId", USER.toString())).startsWith("unknown"));
        assertEquals("bad event", triggers.handle("CART_ABANDONED", Map.of()));
    }
}
