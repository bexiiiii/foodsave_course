package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.application.MarketingPolicy.Priority;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MarketingGuardTest {

    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final ZonedDateTime NOON = ZonedDateTime.of(2026, 11, 12, 12, 0, 0, 0, MarketingGuard.ALMATY);
    private static final String GAP = "push:marketing:last:" + USER;
    private static final String COUNT = "push:marketing:count:" + USER + ":2026-11-12";

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private MarketingGuard guard;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        guard = new MarketingGuard(redis, 10);
    }

    /** Счётчики за сегодня и шесть предыдущих дней. */
    private void counts(String... sevenDays) {
        when(ops.multiGet(anyList())).thenReturn(Arrays.asList(sevenDays));
    }

    private static String sentAgo(Priority p, Duration ago) {
        return p.rank() + ":" + NOON.toInstant().minus(ago).getEpochSecond();
    }

    @Test
    void checkNeverClaims() {
        assertNull(guard.check(USER, Priority.DIGEST, NOON));
        verify(ops, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
        verify(ops, never()).increment(anyString());
    }

    @Test
    void quietHoursBlockBeforeAnythingIsCounted() {
        assertEquals(MarketingGuard.QUIET_HOURS, guard.claim(USER, Priority.TRIGGER, NOON.withHour(22)));
        assertEquals(MarketingGuard.QUIET_HOURS, guard.claim(USER, Priority.TRIGGER, NOON.withHour(8)));
        verify(ops, never()).increment(anyString());
    }

    @Test
    void claimTakesGapAndCountsTheDay() {
        when(ops.setIfAbsent(eq(GAP), anyString(), eq(MarketingGuard.MIN_GAP))).thenReturn(true);
        when(ops.increment(COUNT)).thenReturn(1L);
        assertNull(guard.claim(USER, Priority.DIGEST, NOON));
        verify(ops).setIfAbsent(GAP, "3:" + NOON.toEpochSecond(), MarketingGuard.MIN_GAP);
        verify(ops).increment(COUNT);
        verify(redis).expire(eq(COUNT), any(Duration.class));
    }

    @Test
    void dailyCapIsTwo() {
        counts("2", null, null, null, null, null, null);
        assertEquals(MarketingGuard.DAILY_CAP_REASON, guard.claim(USER, Priority.TRIGGER, NOON));
        verify(ops, never()).increment(anyString());
    }

    @Test
    void weeklyCapIsFiveOverSevenDays() {
        counts("1", "2", null, "1", null, "1", null);
        assertEquals(MarketingGuard.WEEKLY_CAP_REASON, guard.check(USER, Priority.TRIGGER, NOON));
        counts("1", "2", null, "1", null, null, null);
        assertNull(guard.check(USER, Priority.TRIGGER, NOON));
    }

    @Test
    void weekIsTodayAndSixDaysBefore() {
        List<String> keys = MarketingGuard.weekKeys(USER, NOON.toLocalDate());
        assertEquals(7, keys.size());
        assertEquals(COUNT, keys.get(0));
        assertTrue(keys.get(6).endsWith(":2026-11-06"));
    }

    @Test
    void samePriorityNeedsTheFullFourHours() {
        Instant now = NOON.toInstant();
        assertFalse(MarketingGuard.gapPassed(sentAgo(Priority.DIGEST, Duration.ofHours(3)), Priority.DIGEST, now));
        assertTrue(MarketingGuard.gapPassed(sentAgo(Priority.DIGEST, Duration.ofHours(4)), Priority.DIGEST, now));
        assertTrue(MarketingGuard.gapPassed(null, Priority.REACTIVATION, now));
    }

    @Test
    void weakPushAtTenDoesNotEatTheLunchDigest() {
        // «Возврат» в 10:00, подборка в 11:30: подборка важнее и уходит.
        String reactivation = sentAgo(Priority.REACTIVATION, Duration.ofMinutes(90));
        assertTrue(MarketingGuard.gapPassed(reactivation, Priority.DIGEST, NOON.toInstant()));
    }

    @Test
    void eveningDigestDoesNotBlockDayZero() {
        // Подборка в 18:00, «день 0» в 19:00.
        String digest = sentAgo(Priority.DIGEST, Duration.ofMinutes(59));
        assertTrue(MarketingGuard.gapPassed(digest, Priority.ONBOARDING, NOON.toInstant()));
        assertTrue(MarketingGuard.gapPassed(digest, Priority.TRIGGER, NOON.toInstant()));
    }

    @Test
    void lessImportantPushWaitsAfterAMoreImportantOne() {
        String cart = sentAgo(Priority.TRIGGER, Duration.ofHours(2));
        assertFalse(MarketingGuard.gapPassed(cart, Priority.DIGEST, NOON.toInstant()));
        assertFalse(MarketingGuard.gapPassed(cart, Priority.REACTIVATION, NOON.toInstant()));
    }

    @Test
    void evenAMoreImportantPushWaitsFortyFiveMinutes() {
        String digest = sentAgo(Priority.DIGEST, Duration.ofMinutes(20));
        assertFalse(MarketingGuard.gapPassed(digest, Priority.TRIGGER, NOON.toInstant()));
    }

    @Test
    void oldFormatMarkerCountsAsJustSent() {
        assertFalse(MarketingGuard.gapPassed("1", Priority.TRIGGER, NOON.toInstant()));
    }

    @Test
    void moreImportantPushOverwritesTheMarker() {
        String digest = sentAgo(Priority.DIGEST, Duration.ofMinutes(60));
        when(ops.get(GAP)).thenReturn(digest);
        when(ops.setIfAbsent(eq(GAP), anyString(), any(Duration.class))).thenReturn(false);
        assertNull(guard.claim(USER, Priority.ONBOARDING, NOON));
        verify(ops).set(GAP, "2:" + NOON.toEpochSecond(), MarketingGuard.MIN_GAP);
        verify(ops).increment(COUNT);
    }

    @Test
    void gapBlocksAndNothingIsCounted() {
        when(ops.get(GAP)).thenReturn(sentAgo(Priority.DIGEST, Duration.ofHours(1)));
        assertEquals(MarketingGuard.MIN_GAP_REASON, guard.claim(USER, Priority.DIGEST, NOON));
        verify(ops, never()).increment(anyString());
    }

    @Test
    void releaseGivesBackGapAndCount() {
        when(ops.decrement(COUNT)).thenReturn(0L);
        guard.release(USER, NOON.toLocalDate());
        verify(redis).delete(GAP);
        verify(ops).decrement(COUNT);
        verify(redis).delete(COUNT);
    }

    @Test
    void controlGroupIsStableAndAboutTenPercent() {
        int inControl = 0;
        for (int i = 0; i < 5000; i++) {
            UUID u = UUID.nameUUIDFromBytes(("user-" + i).getBytes());
            boolean first = guard.inControlGroup(u);
            assertEquals(first, guard.inControlGroup(u), "same person — same group");
            if (first) inControl++;
        }
        assertTrue(inControl > 400 && inControl < 600, "about 10% of 5000, got " + inControl);
        assertFalse(new MarketingGuard(redis, 0).inControlGroup(USER), "0% — nobody is held back");
    }

    static UserPreferencesResponse prefs(boolean push, boolean marketing, String quietFrom, String quietTo) {
        return UserPreferencesResponse.newBuilder().setPush(push).setMarketing(marketing).setGeoPush(true)
                .setQuietHoursStart(quietFrom).setQuietHoursEnd(quietTo).build();
    }
}
