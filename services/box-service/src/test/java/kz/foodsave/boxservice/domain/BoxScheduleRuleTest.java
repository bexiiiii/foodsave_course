package kz.foodsave.boxservice.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BoxScheduleRuleTest {

    private static final LocalDate MON = LocalDate.of(2026, 1, 5);   // Monday
    private static final LocalTime AT_19 = LocalTime.of(19, 0);

    private BoxScheduleRule rule(Cadence cadence, int mask, Integer interval, LocalDate end) {
        return new BoxScheduleRule(UUID.randomUUID(), UUID.randomUUID(), "r", cadence,
                mask, interval, AT_19, 5, MON, end, true);
    }

    /** Время правила — местное (Алматы). */
    private static Instant local(LocalDate d, int hour) {
        return d.atTime(hour, 0).atZone(ZoneId.of("Asia/Almaty")).toInstant();
    }

    @Test
    void dailySameDayWhenBeforeRunTime() {
        BoxScheduleRule r = rule(Cadence.DAILY, 0, null, null);
        assertEquals(local(MON, 19), r.computeNextRun(local(MON, 18)));
    }

    @Test
    void dailyNextDayWhenAtOrAfterRunTime() {
        BoxScheduleRule r = rule(Cadence.DAILY, 0, null, null);
        assertEquals(local(MON.plusDays(1), 19), r.computeNextRun(local(MON, 19)));
    }

    @Test
    void weekdaysOnlyMondayLandsOnNextMonday() {
        int mondayMask = 1; // bit 0 = Monday
        BoxScheduleRule r = rule(Cadence.WEEKDAYS, mondayMask, null, null);
        assertEquals(local(MON.plusDays(7), 19), r.computeNextRun(local(MON, 20)));
    }

    @Test
    void intervalEveryTwoDays() {
        BoxScheduleRule r = rule(Cadence.INTERVAL, 0, 2, null);
        // matches Jan5, Jan7, Jan9...; after Jan5 20:00 → Jan7 19:00
        assertEquals(local(MON.plusDays(2), 19), r.computeNextRun(local(MON, 20)));
    }

    @Test
    void nullWhenPastEndDate() {
        BoxScheduleRule r = rule(Cadence.DAILY, 0, null, MON);
        assertNull(r.computeNextRun(local(MON, 20)));
    }

    @Test
    void runTimeIsAlmatyLocalNotUtc() {
        BoxScheduleRule r = rule(Cadence.DAILY, 0, null, null);
        LocalDate day = MON;
        Instant next = r.computeNextRun(day.atStartOfDay().toInstant(ZoneOffset.UTC));
        // 19:00 по Алматы (UTC+5) = 14:00 UTC того же дня, а не 19:00 UTC.
        org.assertj.core.api.Assertions.assertThat(next).isEqualTo(day.atTime(14, 0).toInstant(ZoneOffset.UTC));
    }
}
