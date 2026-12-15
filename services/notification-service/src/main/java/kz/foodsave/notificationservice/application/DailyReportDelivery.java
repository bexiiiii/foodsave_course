package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.sender.EmailSender;
import kz.foodsave.notificationservice.sender.TelegramSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;

/**
 * Доставка ежедневного отчёта команде (его собирает analytics-service): в Telegram
 * и на почту. Канал без настроек пропускается с записью в лог; сбой одного
 * получателя не мешает остальным — отчёт важнее, чем единообразие.
 */
@Service
public class DailyReportDelivery {

    private static final Logger log = LoggerFactory.getLogger(DailyReportDelivery.class);

    private final TelegramSender telegram;
    private final EmailSender email;
    private final List<String> chatIds;
    private final List<String> emails;

    public DailyReportDelivery(TelegramSender telegram, EmailSender email,
                               @Value("${foodsave.reports.daily.telegram-chat-ids:}") String chatIds,
                               @Value("${foodsave.reports.daily.emails:}") String emails) {
        this.telegram = telegram;
        this.email = email;
        this.chatIds = split(chatIds);
        this.emails = split(emails);
    }

    public record Result(int telegramSent, int telegramFailed, int emailSent, int emailFailed) {}

    /**
     * @param html Telegram-HTML (только &lt;b&gt;/&lt;a&gt;, переносы — \n)
     * @param text тот же отчёт без разметки — на случай, если HTML не влез в лимит Telegram
     */
    public Result deliver(String date, String subject, String html, String text) {
        return deliver(date, subject, html, text, null);
    }

    /** @param emailHtml свёрстанное письмо из analytics; если его нет — письмо собирается из Telegram-HTML */
    public Result deliver(String date, String subject, String html, String text, String emailHtml) {
        int tgOk = 0, tgFail = 0, mailOk = 0, mailFail = 0;

        if (chatIds.isEmpty()) {
            log.info("daily report {}: telegram skipped — foodsave.reports.daily.telegram-chat-ids is empty", date);
        } else if (!telegram.configured()) {
            log.warn("daily report {}: telegram skipped — TELEGRAM_BOT_TOKEN is not set", date);
        } else {
            String message = telegramText(html, text);
            for (String chat : chatIds) {
                try {
                    telegram.sendHtml(chat, message);
                    tgOk++;
                } catch (Exception e) {
                    tgFail++;
                    log.warn("daily report {}: telegram chat {} failed: {}", date, chat, e.getMessage());
                }
            }
        }

        if (emails.isEmpty()) {
            log.info("daily report {}: email skipped — foodsave.reports.daily.emails is empty", date);
        } else {
            String body = emailHtml != null && !emailHtml.isBlank() ? emailHtml : emailHtml(html);
            for (String to : emails) {
                try {
                    email.send(to, subject, body);
                    mailOk++;
                } catch (Exception e) {
                    mailFail++;
                    log.warn("daily report {}: email to {} failed: {}", date, to, e.getMessage());
                }
            }
        }

        log.info("daily report {} delivered: telegram {}/{}, email {}/{}", date,
                tgOk, tgOk + tgFail, mailOk, mailOk + mailFail);
        return new Result(tgOk, tgFail, mailOk, mailFail);
    }

    /** Отчёт короткий, но если вдруг не влез — лучше обрезанный текст без разметки, чем ошибка 400. */
    static String telegramText(String html, String text) {
        String h = html == null ? "" : html;
        if (h.length() <= 4096) return h;
        String t = text == null ? "" : text;
        String plain = t.length() <= 4000 ? t : t.substring(0, 4000) + "\n…";
        return plain.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Telegram-HTML — валидный HTML; для письма достаточно превратить переносы в &lt;br&gt;. */
    static String emailHtml(String html) {
        String body = html == null ? "" : html.replace("\n", "<br>\n");
        return "<div style=\"font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Arial,sans-serif;"
                + "font-size:14px;line-height:1.5;color:#111\">" + body + "</div>";
    }

    static List<String> split(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return Arrays.stream(csv.split("[,;\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
    }
}
