package kz.foodsave.posservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Куда Poster возвращает заведение после согласия на установку.
 *
 * <p>Адрес открывается в браузере, где про наш JWT ничего не известно, поэтому
 * привязать установку к партнёру прямо здесь нельзя. Код кладётся в Redis на
 * короткое время, а заведение возвращается в приложение и подтверждает
 * подключение через {@code POST /api/v1/partners/me/pos/poster/claim} — там уже
 * есть и partner_id, и права.</p>
 *
 * <p>Код одноразовый и живёт минуты, поэтому Redis достаточно: переживать
 * рестарт сервиса такой записи незачем.</p>
 */
@RestController
@RequestMapping("/api/v1/pos/poster")
@Tag(name = "POS Integration")
public class PosterCallbackController {

    private static final Logger log = LoggerFactory.getLogger(PosterCallbackController.class);

    /** Столько у человека есть, чтобы вернуться в приложение и нажать «Подключить». */
    static final Duration PENDING_TTL = Duration.ofMinutes(15);
    static final String PENDING_PREFIX = "pos:poster:pending:";

    private final StringRedisTemplate redis;

    public PosterCallbackController(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Operation(summary = "Возврат из Poster после установки приложения",
            description = "Poster присылает code и account. Сохраняем их на 15 минут и просим "
                    + "вернуться в приложение FoodSave, где установка привязывается к заведению.")
    @GetMapping(value = "/callback", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> callback(@RequestParam(required = false) String code,
                                           @RequestParam(required = false) String account,
                                           @RequestParam(required = false) String error) {
        if (error != null && !error.isBlank()) {
            log.warn("Poster install declined: {}", error);
            return ResponseEntity.ok(page("Установка отменена",
                    "Poster не передал доступ. Попробуйте подключить кассу ещё раз из приложения FoodSave."));
        }
        if (code == null || code.isBlank() || account == null || account.isBlank()) {
            return ResponseEntity.badRequest().body(page("Чего-то не хватает",
                    "Poster не передал код установки. Начните подключение заново из приложения FoodSave."));
        }
        redis.opsForValue().set(PENDING_PREFIX + account.trim(), code.trim(), PENDING_TTL);
        log.info("Poster install pending for account {}", account);
        return ResponseEntity.ok(page("Почти готово",
                "Вернитесь в приложение FoodSave и нажмите «Подключить Poster» — "
                        + "мы заберём меню заведения."));
    }

    /** Страница открывается в браузере кассира, поэтому без стилей фреймворков. */
    private static String page(String title, String text) {
        return """
                <!doctype html>
                <html lang="ru"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>FoodSave · Poster</title>
                <style>
                  body { margin:0; min-height:100vh; display:flex; align-items:center;
                         justify-content:center; background:#F6F7F9;
                         font:16px/1.5 -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
                         color:#101828; }
                  .card { max-width:420px; margin:16px; padding:32px; background:#fff;
                          border-radius:20px; box-shadow:0 8px 30px rgba(16,24,40,.08); text-align:center; }
                  h1 { margin:0 0 12px; font-size:22px; }
                  p { margin:0; color:#475467; }
                  .dot { width:44px; height:44px; border-radius:50%%; background:#4CAD73; margin:0 auto 20px; }
                </style></head>
                <body><div class="card"><div class="dot"></div><h1>%s</h1><p>%s</p></div></body></html>
                """.formatted(title, text);
    }
}
