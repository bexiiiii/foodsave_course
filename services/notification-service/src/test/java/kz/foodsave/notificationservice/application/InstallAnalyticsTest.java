package kz.foodsave.notificationservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InstallAnalyticsTest {

    private static final Instant T0 = Instant.parse("2026-10-01T06:00:00Z");
    private static final UUID U = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static Instant day(int d) { return T0.plus(Duration.ofDays(d)); }

    private static InstallAnalytics.Row dead(int from, int to, String reason) {
        return new InstallAnalytics.Row(U, "IOS", day(from), day(to), day(to), reason, false, null);
    }

    private static InstallAnalytics.Row alive(int from, int seen) {
        return new InstallAnalytics.Row(U, "IOS", day(from), day(seen), null, null, true, "1.4.0");
    }

    @Test void rotated_tokens_are_one_install() {
        var s = InstallAnalytics.sessions(List.of(dead(0, 10, "REPLACED"), alive(10, 20)));
        assertEquals(1, s.size());
        assertTrue(s.get(0).active);
        assertEquals("1.4.0", s.get(0).appVersion);
    }

    @Test void uninstall_then_new_token_is_reinstall() {
        var s = InstallAnalytics.sessions(List.of(dead(0, 3, "UNINSTALLED"), alive(9, 12)));
        assertEquals(2, s.size());
        var first = s.stream().filter(x -> !x.reinstall).findFirst().orElseThrow();
        var second = s.stream().filter(x -> x.reinstall).findFirst().orElseThrow();
        assertTrue(first.uninstalled());
        assertEquals(Duration.ofDays(3), first.lifetime());
        assertTrue(second.active);
    }

    @Test void logout_is_not_uninstall() {
        var s = InstallAnalytics.sessions(List.of(dead(0, 5, "LOGGED_OUT")));
        assertEquals(1, s.size());
        assertFalse(s.get(0).uninstalled());
        assertFalse(s.get(0).aliveAt(day(6)));
        assertTrue(s.get(0).aliveAt(day(4)));
    }

    @Test void buckets_and_median() {
        var s = InstallAnalytics.sessions(List.of(dead(0, 0, "UNINSTALLED")));
        // Нулевая длительность — «в тот же день».
        assertEquals(1, InstallAnalytics.buckets(s).get(0).count());
        assertEquals(0.0, InstallAnalytics.medianHours(s));
        assertNull(InstallAnalytics.medianHours(List.of()));
        assertNull(InstallAnalytics.pct(1, 0));
        assertEquals(33.3, InstallAnalytics.pct(1, 3));
    }
}
