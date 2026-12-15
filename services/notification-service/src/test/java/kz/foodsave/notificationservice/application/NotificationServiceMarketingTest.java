package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.Channel;
import kz.foodsave.notificationservice.domain.DeliveryLog;
import kz.foodsave.notificationservice.domain.InAppNotification;
import kz.foodsave.notificationservice.domain.NotificationTemplate;
import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.notificationservice.domain.UserDevice;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.notificationservice.sender.PushSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Правила маркетинговых пушей: лимит частоты, согласие, язык, привязка к кампании. */
class NotificationServiceMarketingTest {

    private static final UUID ANNA = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID BORIS = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
    private static final String FAVORITE = "FAVORITE_PARTNER_RESTOCKED";
    private static final String LINK = "foodsave://box/42?campaign=favorite_restocked";

    private Repos.TemplateRepo templates;
    private Repos.UserDeviceRepo devices;
    private Repos.DeliveryLogRepo deliveryLog;
    private Repos.InAppNotificationRepo inbox;
    private PushSender push;
    private MarketingGuard guard;
    private NeighbourClients neighbours;
    private PushSentPublisher sentEvents;
    private NotificationService service;

    @BeforeEach
    void setUp() {
        templates = mock(Repos.TemplateRepo.class);
        devices = mock(Repos.UserDeviceRepo.class);
        deliveryLog = mock(Repos.DeliveryLogRepo.class);
        inbox = mock(Repos.InAppNotificationRepo.class);
        push = mock(PushSender.class);
        guard = mock(MarketingGuard.class);
        neighbours = mock(NeighbourClients.class);
        sentEvents = mock(PushSentPublisher.class);
        PlatformSettingsService platform = mock(PlatformSettingsService.class);
        when(platform.templateEnabled(anyString())).thenReturn(true);
        when(inbox.save(any(InAppNotification.class))).thenAnswer(i -> i.getArgument(0));
        when(templates.findByPk(any())).thenAnswer(i -> {
            NotificationTemplate.Pk pk = i.getArgument(0);
            return Optional.of(new NotificationTemplate(pk, "title-" + pk.getLocale(), "body"));
        });
        service = new NotificationService(templates, devices, deliveryLog, inbox, mock(StringRedisTemplate.class),
                mock(JdbcTemplate.class), List.of(), push, platform, guard, neighbours, sentEvents);
    }

    private void hasDevice(UUID user, String token, String locale) {
        when(devices.findByUserIdAndAppContextAndActiveTrue(user, "CUSTOMER"))
                .thenReturn(List.of(new UserDevice(user, token, locale, "ios")));
    }

    private void fcmAccepts(boolean ok) {
        when(push.sendMulticast(anyList(), anyString(), anyString(), anyMap())).thenAnswer(i -> {
            List<String> tokens = i.getArgument(0);
            return tokens.stream().map(t -> new PushSender.Outcome(t, ok, ok ? "msg" : null,
                    ok ? null : "FCM send failed", false)).toList();
        });
        when(push.sendBatch(anyList())).thenAnswer(i -> {
            List<PushSender.Request> reqs = i.getArgument(0);
            return reqs.stream().map(r -> new PushSender.Outcome(r.token(), ok, ok ? "msg" : null,
                    ok ? null : "FCM send failed", false)).toList();
        });
    }

    private List<DeliveryLog> savedLogs() {
        List<DeliveryLog> out = new ArrayList<>();
        ArgumentCaptor<DeliveryLog> one = ArgumentCaptor.forClass(DeliveryLog.class);
        verify(deliveryLog, org.mockito.Mockito.atLeast(0)).save(one.capture());
        out.addAll(one.getAllValues());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DeliveryLog>> many = ArgumentCaptor.forClass(List.class);
        verify(deliveryLog, org.mockito.Mockito.atLeast(0)).saveAll(many.capture());
        many.getAllValues().forEach(out::addAll);
        return out;
    }

    @Test
    void noDeviceDoesNotBurnTheFrequencyCap() {
        when(devices.findByUserIdAndAppContextAndActiveTrue(ANNA, "CUSTOMER")).thenReturn(List.of());

        NotificationService.Result r = service.send(Channel.PUSH, ANNA, FAVORITE, Map.of(), null, null, LINK, true);

        assertFalse(r.success());
        verify(guard, never()).claim(eq(ANNA), any());
        verify(guard, never()).release(ANNA);
    }

    @Test
    void capIsClaimedOnlyWhenThereIsADeviceAndKeptOnSuccess() {
        hasDevice(ANNA, "tok-a", "ru");
        fcmAccepts(true);

        NotificationService.Result r = service.send(Channel.PUSH, ANNA, FAVORITE, Map.of(), null, null, LINK, true);

        assertTrue(r.success());
        assertNull(r.error());
        verify(guard).claim(eq(ANNA), any());
        verify(guard, never()).release(ANNA);
    }

    @Test
    void failedSendGivesTheCapBack() {
        hasDevice(ANNA, "tok-a", "ru");
        fcmAccepts(false);

        NotificationService.Result r = service.send(Channel.PUSH, ANNA, FAVORITE, Map.of(), null, null, LINK, true);

        assertFalse(r.success());
        verify(guard).claim(eq(ANNA), any());
        verify(guard).release(ANNA);
    }

    @Test
    void suppressedPushLeavesNoInboxRowAndNoClaim() {
        hasDevice(ANNA, "tok-a", "ru");
        when(guard.check(eq(ANNA), any())).thenReturn(MarketingGuard.QUIET_HOURS);

        NotificationService.Result r = service.send(Channel.PUSH, ANNA, FAVORITE, Map.of(), null, null, LINK, true);

        assertTrue(r.success());
        assertEquals(MarketingGuard.QUIET_HOURS, r.error());
        verify(guard, never()).claim(eq(ANNA), any());
        verify(inbox, never()).save(any(InAppNotification.class));
        verify(push, never()).sendMulticast(anyList(), anyString(), anyString(), anyMap());
        assertEquals(DeliveryLog.Status.SKIPPED, savedLogs().get(0).getStatus());
    }

    @Test
    void controlGroupGetsNoPushAndNoInboxRowButIsCountedAndReported() {
        hasDevice(ANNA, "tok-a", "ru");
        when(guard.inControlGroup(ANNA)).thenReturn(true);

        NotificationService.Result r = service.send(Channel.PUSH, ANNA, FAVORITE, Map.of(), null, null, LINK, true);

        assertTrue(r.success());
        assertEquals(MarketingGuard.CONTROL_GROUP, r.error());
        verify(guard).claim(eq(ANNA), eq(MarketingPolicy.Priority.TRIGGER));
        verify(push, never()).sendMulticast(anyList(), anyString(), anyString(), anyMap());
        verify(inbox, never()).save(any(InAppNotification.class));
        verify(sentEvents).withheld(ANNA, FAVORITE, "favorite_restocked");
        DeliveryLog log = savedLogs().get(0);
        assertEquals(DeliveryLog.Status.SKIPPED, log.getStatus());
        assertEquals(MarketingGuard.CONTROL_GROUP, log.getErrorMessage());
    }

    @Test
    void controlGroupStillGetsTransactionalPushes() {
        hasDevice(ANNA, "tok-a", "ru");
        when(guard.inControlGroup(ANNA)).thenReturn(true);
        fcmAccepts(true);

        NotificationService.Result r = service.send(Channel.PUSH, ANNA, "ORDER_READY", Map.of(), "ru", null,
                "foodsave://orders/1", true);

        assertTrue(r.success());
        assertNull(r.error());
        verify(guard, never()).check(any(), any());
        verify(guard, never()).claim(any(), any());
        verify(push).sendMulticast(anyList(), anyString(), anyString(), anyMap());
    }

    @Test
    void pushIsClaimedWithThePriorityOfItsTemplate() {
        hasDevice(ANNA, "tok-a", "ru");
        fcmAccepts(true);

        service.send(Channel.PUSH, ANNA, "DAY7_NO_REPEAT", Map.of(), null, null, "foodsave://box/1?campaign=day7_no_repeat", true);
        service.send(Channel.PUSH, ANNA, "PEAK_DIGEST_LUNCH", Map.of(), null, null, "foodsave://box/1?campaign=peak_lunch", true);

        verify(guard).claim(ANNA, MarketingPolicy.Priority.REACTIVATION);
        verify(guard).claim(ANNA, MarketingPolicy.Priority.DIGEST);
    }

    @Test
    void localeComesFromTheDeviceWhenNotGiven() {
        hasDevice(ANNA, "tok-a", "kk-KZ");
        fcmAccepts(true);

        service.send(Channel.PUSH, ANNA, FAVORITE, Map.of(), null, null, LINK, true);

        verify(push).sendMulticast(anyList(), eq("title-kz"), anyString(), anyMap());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pushCarriesNotificationAndCampaignIdsAndLogKeepsThem() {
        hasDevice(ANNA, "tok-a", "ru");
        fcmAccepts(true);

        service.send(Channel.PUSH, ANNA, FAVORITE, Map.of(), null, null, LINK, true);

        ArgumentCaptor<Map<String, String>> data = ArgumentCaptor.forClass(Map.class);
        verify(push).sendMulticast(anyList(), anyString(), anyString(), data.capture());
        String notificationId = data.getValue().get("notificationId");
        assertNotNull(notificationId);
        assertEquals("favorite_restocked", data.getValue().get("campaignId"));
        assertEquals(FAVORITE, data.getValue().get("templateId"));

        DeliveryLog sent = savedLogs().stream().filter(l -> l.getStatus() == DeliveryLog.Status.SENT).findFirst().orElseThrow();
        assertEquals(notificationId, sent.getNotificationId().toString());
        assertEquals("favorite_restocked", sent.getCampaignId());
        verify(sentEvents).published(eq(UUID.fromString(notificationId)), eq(ANNA), eq(FAVORITE),
                eq("favorite_restocked"), eq(null), eq(null), eq(1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void broadcastPushesEveryoneWithPushOnAndWithinTheCap() {
        UUID broadcast = UUID.fromString("cccccccc-0000-0000-0000-000000000003");
        UUID capped = UUID.fromString("dddddddd-0000-0000-0000-000000000004");
        when(devices.findByAppContextAndActiveTrue("CUSTOMER")).thenReturn(List.of(
                new UserDevice(ANNA, "tok-a", "ru", "ios"),
                new UserDevice(BORIS, "tok-b", "ru", "android"),
                new UserDevice(capped, "tok-c", "ru", "android")));
        when(neighbours.preferences(ANNA)).thenReturn(Optional.of(MarketingGuardTest.prefs(true, false, "", "")));
        // Борис выключил пуши совсем; у Анны нет согласия на рекламу — рассылке оно не нужно.
        when(neighbours.preferences(BORIS)).thenReturn(Optional.of(MarketingGuardTest.prefs(false, true, "", "")));
        when(neighbours.preferences(capped)).thenReturn(Optional.of(MarketingGuardTest.prefs(true, true, "", "")));
        when(guard.claim(eq(capped), any())).thenReturn(MarketingGuard.DAILY_CAP_REASON);
        fcmAccepts(true);

        NotificationService.FanoutResult r = service.fanout(broadcast, List.of(ANNA, BORIS, capped), "BROADCAST",
                "Скидки", "Текст", "CUSTOMER");

        assertEquals(3, r.inboxCount(), "the message is in everyone's inbox");
        assertEquals(1, r.sent());
        ArgumentCaptor<List<PushSender.Request>> requests = ArgumentCaptor.forClass(List.class);
        verify(push).sendBatch(requests.capture());
        assertEquals(List.of("tok-a"), requests.getValue().stream().map(PushSender.Request::token).toList());
        Map<String, String> data = requests.getValue().get(0).data();
        assertEquals("broadcast_" + broadcast, data.get("campaignId"));
        assertEquals("/notifications", data.get("deepLink"));
        assertNotNull(data.get("notificationId"));

        verify(guard, never()).claim(eq(BORIS), any());
        List<DeliveryLog> logs = savedLogs();
        assertEquals(2, logs.stream().filter(l -> l.getStatus() == DeliveryLog.Status.SKIPPED).count());
        assertTrue(logs.stream().anyMatch(l -> BORIS.equals(l.getUserId())
                && MarketingGuard.BY_PREFERENCES.equals(l.getErrorMessage())));
        assertTrue(logs.stream().anyMatch(l -> capped.equals(l.getUserId())
                && MarketingGuard.DAILY_CAP_REASON.equals(l.getErrorMessage())));
        assertTrue(logs.stream().allMatch(l -> broadcast.equals(l.getBroadcastId())));
        verify(sentEvents).published(any(UUID.class), eq(ANNA), eq("BROADCAST"), eq("broadcast_" + broadcast),
                eq(broadcast), eq("Скидки"), anyInt());
    }

    @Test
    void broadcastThatFcmRejectsGivesTheCapBack() {
        when(devices.findByAppContextAndActiveTrue("CUSTOMER"))
                .thenReturn(List.of(new UserDevice(ANNA, "tok-a", "ru", "ios")));
        when(neighbours.preferences(ANNA)).thenReturn(Optional.of(MarketingGuardTest.prefs(true, true, "", "")));
        fcmAccepts(false);

        service.fanout(null, List.of(ANNA), "AUTOMATION", "t", "b", "CUSTOMER");

        verify(guard).claim(eq(ANNA), any());
        verify(guard).release(ANNA);
    }

    @Test
    void partnerBroadcastIsNotMarketing() {
        when(devices.findByAppContextAndActiveTrue("PARTNER_PRO"))
                .thenReturn(List.of(new UserDevice(ANNA, "tok-p", "ru", "android", "PARTNER_PRO")));
        fcmAccepts(true);

        NotificationService.FanoutResult r = service.fanout(null, List.of(ANNA), "AUTOMATION", "t", "b", "PARTNER_PRO");

        assertEquals(1, r.sent());
        verify(guard, never()).claim(any(), any());
        verify(neighbours, never()).preferences(any());
    }
}
