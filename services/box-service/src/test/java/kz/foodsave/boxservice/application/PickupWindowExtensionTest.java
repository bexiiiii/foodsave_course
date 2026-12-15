package kz.foodsave.boxservice.application;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PickupWindowExtensionTest {

    // 13 ноября 2026 — пятница (ISO 5).
    private static Instant at(int day, int hour, int minute) {
        return LocalDateTime.of(2026, 11, day, hour, minute).atZone(PickupWindowExtension.ZONE).toInstant();
    }

    private static Map<Integer, PickupWindowExtension.Day> everyDay(String open, String close) {
        Map<Integer, PickupWindowExtension.Day> hours = new HashMap<>();
        for (int d = 1; d <= 7; d++) {
            hours.put(d, new PickupWindowExtension.Day(true, LocalTime.parse(open), LocalTime.parse(close)));
        }
        return hours;
    }

    @Test
    void lastSlotOfTheDayRunsToClosingAfterMidnight() {
        assertEquals(at(14, 1, 0),
                PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 55), everyDay("09:00", "01:00")));
        assertEquals(at(14, 1, 0),
                PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 45), everyDay("09:00", "01:00")));
    }

    @Test
    void closingAtMidnightCountsAsNextDay() {
        assertEquals(at(14, 0, 0),
                PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 55), everyDay("10:00", "00:00")));
    }

    @Test
    void earlierEndIsTheVenueChoice() {
        assertEquals(at(13, 23, 30),
                PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 30), everyDay("09:00", "01:00")));
        assertEquals(at(13, 21, 0),
                PickupWindowExtension.extend(at(13, 19, 0), at(13, 21, 0), everyDay("09:00", "01:00")));
    }

    @Test
    void venueClosingBeforeMidnightIsNotExtended() {
        assertEquals(at(13, 23, 55),
                PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 55), everyDay("09:00", "23:00")));
    }

    @Test
    void dayOffOrUnknownHoursLeaveTheWindowAlone() {
        Map<Integer, PickupWindowExtension.Day> hours = everyDay("09:00", "01:00");
        hours.put(5, new PickupWindowExtension.Day(false, null, null));
        assertEquals(at(13, 23, 55), PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 55), hours));
        assertEquals(at(13, 23, 55), PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 55), Map.of()));
        assertEquals(at(13, 23, 55), PickupWindowExtension.extend(at(13, 19, 0), at(13, 23, 55), null));
    }

    @Test
    void windowAlreadyPastMidnightIsKept() {
        assertEquals(at(14, 0, 30),
                PickupWindowExtension.extend(at(13, 19, 0), at(14, 0, 30), everyDay("09:00", "01:00")));
    }
}
