package kz.foodsave.notificationservice.application;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Идентификатор кампании пуша — то, по чему отправки сводятся с открытиями и заказами.
 * Уходит в data пуша ({@code campaignId}), в delivery_log и в аналитику.
 */
public final class PushAttribution {

    private static final Pattern CAMPAIGN_PARAM = Pattern.compile("[?&]campaign=([A-Za-z0-9_-]{1,96})");

    private PushAttribution() {}

    /**
     * Рассылка — {@code broadcast_<id>}; иначе campaign из deep link (его же
     * запоминает приложение); иначе имя шаблона строчными.
     */
    public static String campaignId(String templateId, String deepLink, UUID broadcastId) {
        if (broadcastId != null) return "broadcast_" + broadcastId;
        if (deepLink != null) {
            Matcher m = CAMPAIGN_PARAM.matcher(deepLink);
            if (m.find()) return m.group(1);
        }
        return templateId == null || templateId.isBlank() ? null : templateId.toLowerCase(java.util.Locale.ROOT);
    }
}
