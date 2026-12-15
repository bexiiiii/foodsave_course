package kz.foodsave.posservice.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.posservice.application.PosterAppService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Что вызывает приложение FoodSave, встроенное в кассу Poster.
 *
 * <p>JWT у кассы нет, поэтому доверие строится на подписи: запросы идут через
 * {@code Poster.makeRequest}, Poster проксирует их и подписывает
 * {@code X-Poster-Signature} = md5(url + тело + {@code X-Poster-Time} + application_secret).
 * Заведение определяется по {@code X-Poster-Url} — логину аккаунта, который мы
 * сохранили при установке приложения.</p>
 */
@RestController
@RequestMapping("/api/v1/pos/poster/app")
@Tag(name = "POS Integration")
public class PosterAppController {

    private static final Logger log = LoggerFactory.getLogger(PosterAppController.class);

    private final PosterAppService app;
    private final ObjectMapper mapper;
    /** Публичный адрес, каким его видел Poster: по нему и считается подпись. */
    private final String publicBaseUrl;

    public PosterAppController(PosterAppService app, ObjectMapper mapper,
                               @org.springframework.beans.factory.annotation.Value(
                                       "${foodsave.pos.poster.public-base-url:}") String publicBaseUrl) {
        this.app = app;
        this.mapper = mapper;
        this.publicBaseUrl = publicBaseUrl == null ? "" : publicBaseUrl.trim().replaceAll("/+$", "");
    }

    @Operation(summary = "Заведение, за которым закреплена касса",
            description = "Приложение зовёт этот метод при открытии: показать название "
                    + "и убедиться, что касса привязана к заведению FoodSave.")
    @GetMapping("/context")
    public ResponseEntity<PosterAppService.AppContext> context(
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), null, time, signature);
        return ResponseEntity.ok(app.context(account));
    }

    @Operation(summary = "Создать бокс из позиций кассы")
    @PostMapping("/boxes")
    public ResponseEntity<PosterAppService.CreatedBox> createBox(
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            @RequestBody String rawBody,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), rawBody, time, signature);
        PosterAppService.CreateBoxCommand command;
        try {
            command = mapper.readValue(rawBody, PosterAppService.CreateBoxCommand.class);
        } catch (Exception e) {
            // Poster проксирует тело сам, поэтому важно видеть, в каком виде оно дошло.
            log.warn("Poster app: не разобрали тело [{}]: {}",
                    rawBody == null ? "null" : rawBody.substring(0, Math.min(400, rawBody.length())),
                    e.getMessage());
            throw new FoodSaveException("BAD_REQUEST", "Не разобрали тело запроса");
        }
        return ResponseEntity.ok(app.createBox(account, command));
    }

    @Operation(summary = "Шаблоны боксов заведения")
    @GetMapping("/templates")
    public ResponseEntity<Map<String, Object>> templates(
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), null, time, signature);
        return ResponseEntity.ok(Map.of("items", app.templates(account)));
    }

    @Operation(summary = "Боксы заведения: склад целиком, включая скрытые")
    @GetMapping("/boxes")
    public ResponseEntity<Map<String, Object>> boxes(
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), null, time, signature);
        return ResponseEntity.ok(Map.of("items", app.boxes(account)));
    }

    @Operation(summary = "Изменить бокс: название, цену, количество, окно выдачи")
    @PutMapping("/boxes/{boxId}")
    public ResponseEntity<PosterAppService.BoxRow> updateBox(
            @PathVariable String boxId,
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            @RequestBody String rawBody,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), rawBody, time, signature);
        return ResponseEntity.ok(app.updateBox(account, boxId, parseCommand(rawBody)));
    }

    @Operation(summary = "Скрыть бокс от покупателей или вернуть в продажу")
    @PostMapping("/boxes/{boxId}/hidden")
    public ResponseEntity<PosterAppService.BoxRow> setHidden(
            @PathVariable String boxId,
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            @RequestBody String rawBody,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), rawBody, time, signature);
        boolean hidden;
        try {
            hidden = mapper.readTree(rawBody).path("hidden").asBoolean(true);
        } catch (Exception e) {
            throw new FoodSaveException("BAD_REQUEST", "Не разобрали тело запроса");
        }
        return ResponseEntity.ok(app.setBoxHidden(account, boxId, hidden));
    }

    @Operation(summary = "Удалить бокс (нельзя, если по нему есть активные заказы)")
    @DeleteMapping("/boxes/{boxId}")
    public ResponseEntity<Void> deleteBox(
            @PathVariable String boxId,
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), null, time, signature);
        app.deleteBox(account, boxId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Заказы заведения за день",
            description = "date в формате ГГГГ-ММ-ДД; без параметра — сегодняшние.")
    @GetMapping("/orders")
    public ResponseEntity<Map<String, Object>> orders(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String date,
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), null, time, signature);
        return ResponseEntity.ok(Map.of("items", app.orders(account, date)));
    }

    @Operation(summary = "Показать заказ по коду, не выдавая его",
            description = "Кассир сначала видит, какой бокс и сколько штук отдаёт, "
                    + "и только потом подтверждает выдачу.")
    @PostMapping("/orders/lookup")
    public ResponseEntity<PosterAppService.PickupPreview> lookup(
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            @RequestBody String rawBody,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), rawBody, time, signature);
        return ResponseEntity.ok(app.lookup(account, codeOf(rawBody)));
    }

    @Operation(summary = "Выдать заказ по коду покупателя")
    @PostMapping("/orders/pickup")
    public ResponseEntity<PosterAppService.PickupResult> pickup(
            @RequestHeader(value = "X-Poster-Url", required = false) String account,
            @RequestHeader(value = "X-Poster-Time", required = false) String time,
            @RequestHeader(value = "X-Poster-Signature", required = false) String signature,
            @RequestBody String rawBody,
            jakarta.servlet.http.HttpServletRequest request) {
        app.verify(fullUrl(request), rawBody, time, signature);
        return ResponseEntity.ok(app.pickup(account, codeOf(rawBody)));
    }

    private String codeOf(String rawBody) {
        try {
            return mapper.readTree(rawBody).path("code").asText("");
        } catch (Exception e) {
            throw new FoodSaveException("BAD_REQUEST", "Не разобрали тело запроса");
        }
    }

    private PosterAppService.CreateBoxCommand parseCommand(String rawBody) {
        try {
            return mapper.readValue(rawBody, PosterAppService.CreateBoxCommand.class);
        } catch (Exception e) {
            log.warn("Poster app: не разобрали тело [{}]: {}",
                    rawBody == null ? "null" : rawBody.substring(0, Math.min(400, rawBody.length())),
                    e.getMessage());
            throw new FoodSaveException("BAD_REQUEST", "Не разобрали тело запроса");
        }
    }

    /**
     * Подпись Poster считается по адресу, который видел сам Poster. За gateway
     * запрос приходит уже с внутренним хостом (pos-integration:8085), поэтому
     * публичную часть берём из конфига, а не из заголовков.
     */
    private String fullUrl(jakarta.servlet.http.HttpServletRequest request) {
        String query = request.getQueryString();
        String base = publicBaseUrl.isBlank()
                ? request.getScheme() + "://" + request.getHeader("Host")
                : publicBaseUrl;
        return base + request.getRequestURI() + (query == null ? "" : "?" + query);
    }
}
