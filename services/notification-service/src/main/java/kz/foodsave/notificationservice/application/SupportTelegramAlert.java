package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.notificationservice.sender.TelegramSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Покупатель написал в поддержку из приложения → сообщение команде в Telegram:
 * кто пишет и что именно. Уходит тем же ботом и в те же чаты, что и оповещения
 * о заказах, — команда читает их с телефона, не открывая админку.
 *
 * <p>Каждое сообщение покупателя — отдельное сообщение в Telegram (без склейки,
 * в отличие от пуша админке): иначе продолжение переписки не видно. Сбой одного
 * чата не мешает остальным; обращение в любом случае остаётся во «Входящих».</p>
 */
@Service
public class SupportTelegramAlert {

    private static final Logger log = LoggerFactory.getLogger(SupportTelegramAlert.class);
    /** Запас под заголовок с именем: лимит Telegram — 4096 знаков на сообщение. */
    static final int MAX_TEXT = 3500;

    private final TelegramSender telegram;
    private final NeighbourClients neighbours;
    private final List<String> chatIds;

    public SupportTelegramAlert(TelegramSender telegram, NeighbourClients neighbours,
                                @Value("${foodsave.support.telegram-chat-ids:}") String chatIds) {
        this.telegram = telegram;
        this.neighbours = neighbours;
        this.chatIds = DailyReportDelivery.split(chatIds);
    }

    /**
     * @param userId keycloak-id покупателя из события обращения
     * @param text   текст сообщения; пустой — берётся тема обращения
     * @return сколько чатов получили сообщение
     */
    public int customerWrote(String userId, String text, String subject) {
        String body = firstNonBlank(text, subject);
        if (body == null) return 0;
        if (chatIds.isEmpty() || !telegram.configured()) {
            log.info("support telegram alert skipped — bot token or foodsave.support.telegram-chat-ids is not set");
            return 0;
        }
        String message = render(customerName(userId), body);
        int sent = 0;
        for (String chat : chatIds) {
            try {
                telegram.sendHtml(chat, message);
                sent++;
            } catch (Exception e) {
                log.warn("support telegram alert to chat {} failed: {}", chat, e.getMessage());
            }
        }
        return sent;
    }

    /** «Имя Фамилия»; нет имени — телефон; нет и его (или user-service молчит) — «покупатель». */
    String customerName(String userId) {
        try {
            UUID id = UUID.fromString(userId);
            var c = neighbours.contacts(List.of(id)).get(id.toString());
            if (c == null) return "покупатель";
            String name = (c.getFirstName() + " " + c.getLastName()).trim();
            if (!name.isEmpty()) return name;
            return c.getPhone().isBlank() ? "покупатель" : c.getPhone().trim();
        } catch (Exception e) {
            return "покупатель";
        }
    }

    static String render(String name, String text) {
        String t = text.trim();
        if (t.length() > MAX_TEXT) t = t.substring(0, MAX_TEXT) + "…";
        return "💬 Пишет в поддержку <b>" + esc(name) + "</b> с таким текстом:\n" + esc(t);
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a;
        if (b != null && !b.isBlank()) return b;
        return null;
    }

    /** Текст покупателя идёт в parse_mode=HTML — «<» в нём сломал бы отправку. */
    private static String esc(String v) {
        return v == null ? "" : v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
