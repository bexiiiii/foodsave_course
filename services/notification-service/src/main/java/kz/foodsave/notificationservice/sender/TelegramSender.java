package kz.foodsave.notificationservice.sender;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Telegram Bot API, метод sendMessage (https://core.telegram.org/bots/api#sendmessage).
 * Пока только служебные сообщения команде (ежедневный отчёт) — поэтому не
 * {@link ChannelSender}: покупателям в Telegram ничего не шлём.
 *
 * <p>Токен бота — из {@code TELEGRAM_BOT_TOKEN}; пустой — канал считается
 * не настроенным. Токен входит в URL, поэтому из текстов ошибок он вырезается.</p>
 */
@Component
public class TelegramSender {

    private static final Logger log = LoggerFactory.getLogger(TelegramSender.class);
    private static final String API = "https://api.telegram.org";
    /** Лимит sendMessage на длину текста после разбора разметки. */
    static final int MAX_LENGTH = 4096;

    private final String token;
    private final RestClient http;
    private final ObjectMapper mapper;

    @Autowired
    public TelegramSender(@Value("${foodsave.notification.telegram.bot-token:}") String token,
                          ObjectMapper mapper) {
        this(token, mapper, RestClient.builder().build());
    }

    TelegramSender(String token, ObjectMapper mapper, RestClient http) {
        this.token = token == null ? "" : token.trim();
        this.mapper = mapper;
        this.http = http;
    }

    public boolean configured() {
        return !token.isBlank();
    }

    /**
     * Отправить сообщение с parse_mode=HTML.
     *
     * @return message_id из ответа Telegram
     * @throws RuntimeException если Telegram ответил ошибкой или недоступен
     */
    public String sendHtml(String chatId, String html) {
        if (!configured()) throw new IllegalStateException("TELEGRAM_BOT_TOKEN is not set");
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("chat_id", chatId);
            body.put("text", html);
            body.put("parse_mode", "HTML");
            body.put("disable_web_page_preview", true);
            String response = http.post()
                    // URI целиком, а не шаблон: строгое кодирование превратило бы «:» токена в %3A.
                    .uri(java.net.URI.create(API + "/bot" + token + "/sendMessage"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(body))
                    .retrieve()
                    .body(String.class);
            JsonNode root = mapper.readTree(response == null ? "{}" : response);
            if (!root.path("ok").asBoolean(false)) {
                throw new IllegalStateException("Telegram error: " + root.path("description").asText("unknown"));
            }
            return root.path("result").path("message_id").asText("ok");
        } catch (Exception e) {
            String msg = redact(e.getMessage());
            log.debug("telegram send to {} failed: {}", chatId, msg);
            throw new RuntimeException("Telegram send failed: " + msg);
        }
    }

    /** Токен бота даёт полный доступ к нему — в логи и исключения он попадать не должен. */
    String redact(String message) {
        if (message == null) return "";
        return token.isBlank() ? message : message.replace(token, "***");
    }
}
