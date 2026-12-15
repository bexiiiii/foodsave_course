package kz.foodsave.notificationservice.application;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

/** Stable A/B/C assignment for the Lunch and Evening new-box experiments. */
public final class NewBoxExperiment {
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");

    private NewBoxExperiment() {}

    public static String campaignFor(UUID userId, ZonedDateTime now) {
        String slot = isLunch(now) ? "LUNCH" : "EVENING";
        int variant = Math.floorMod(userId.hashCode(), 3);
        return "new_box_" + slot.toLowerCase() + "_" + (char) ('a' + variant);
    }

    public static String templateFor(String campaign) {
        return campaign.toUpperCase();
    }

    /** Утро и обед — «на обед»; с 15:00 — «вечером». Иначе в 8 утра уходило «Вечером можно забрать». */
    public static boolean isLunch(ZonedDateTime now) {
        int hour = now.withZoneSameInstant(KZ).getHour();
        return hour >= 5 && hour < 15;
    }

    public static ZonedDateTime now() { return ZonedDateTime.now(KZ); }
}
