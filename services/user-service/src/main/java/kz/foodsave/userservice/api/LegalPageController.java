package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Hidden;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.userservice.application.CmsService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/**
 * Юридические документы как обычные веб-страницы: ссылку можно открыть в
 * браузере, дать в App Store / Google Play и показать в WebView приложения.
 * Текст берётся из CMS — юрист правит его через PUT /api/v1/admin/content,
 * страница обновляется сама.
 */
@Hidden
@RestController
public class LegalPageController {

    /** Короткий адрес → ключ в CMS и заголовок на случай пустого title (список — CmsService.LEGAL_DOCS). */
    private static final Map<String, String[]> DOCS = CmsService.LEGAL_DOCS.stream()
            .collect(java.util.stream.Collectors.toMap(CmsService.LegalDoc::slug,
                    d -> new String[]{d.key(), d.title()}));

    private final CmsService cms;

    public LegalPageController(CmsService cms) {
        this.cms = cms;
    }

    @GetMapping(value = "/api/v1/legal/page/{slug}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(@PathVariable String slug,
                                       @RequestParam(required = false, defaultValue = "ru") String locale) {
        if ("delete-account".equals(slug)) return deleteAccountPage();
        String[] doc = DOCS.get(slug);
        if (doc == null) return notFound();
        String title;
        String body;
        String updated;
        try {
            var content = cms.get(doc[0], locale);
            title = content.getTitle() == null || content.getTitle().isBlank() ? doc[1] : content.getTitle();
            body = content.getBody();
            updated = content.getUpdatedAt() == null ? "" : DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru"))
                    .withZone(ZoneId.of("Asia/Almaty")).format(content.getUpdatedAt());
        } catch (NotFoundException e) {
            return notFound();
        }
        StringBuilder nav = new StringBuilder();
        for (CmsService.LegalDoc legal : CmsService.LEGAL_DOCS) {
            String e = legal.slug();
            String[] d = DOCS.get(e);
            // Документ, который ещё не написали (например, оферта), в меню не показываем.
            if (!e.equals(slug) && !cms.exists(d[0])) continue;
            nav.append("<a").append(e.equals(slug) ? " class=\"on\"" : "")
                    .append(" href=\"/legal/").append(e).append("\">").append(d[1]).append("</a>");
        }
        // Тело — HTML из CMS, его пишет администратор; скрипты там не нужны и
        // запрещены заголовком CSP ниже.
        return htmlPage(title, nav.toString(), updated, body);
    }

    /**
     * Страница удаления аккаунта — её требует Google Play: ссылка, по которой
     * человек без приложения узнаёт, как удалить аккаунт и что с данными.
     */
    private ResponseEntity<String> deleteAccountPage() {
        String body = "<h1>Удаление аккаунта FoodSave</h1>"
                + "<h2>В приложении</h2><ol>"
                + "<li>Откройте приложение FoodSave или FoodSave Partner и войдите в аккаунт.</li>"
                + "<li>Перейдите в «Профиль».</li>"
                + "<li>Нажмите «Удалить аккаунт» и подтвердите.</li></ol>"
                + "<h2>Без приложения</h2>"
                + "<p>Напишите на <a href=\"mailto:info@foodsave.kz\">info@foodsave.kz</a> с адреса или номера телефона, "
                + "привязанного к аккаунту, с темой «Удаление аккаунта». Мы удалим аккаунт и сообщим об этом.</p>"
                + "<h2>Что происходит с данными</h2>"
                + "<p>Вход блокируется сразу. Персональные данные удаляются или обезличиваются в течение 30 дней. "
                + "История заказов хранится в обезличенном виде столько, сколько требует законодательство "
                + "о бухгалтерском учёте и налогах.</p>"
                + "<p>ТОО «FOODSAVE», БИН 260240032394.</p>";
        return htmlPage("Удаление аккаунта", "", "", body);
    }

    private ResponseEntity<String> htmlPage(String title, String nav, String updated, String body) {
        String html = "<!doctype html><html lang=\"ru\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + esc(title) + " · FoodSave</title>"
                + "<meta name=\"description\" content=\"" + esc(title) + " сервиса FoodSave\">"
                + "<style>*{box-sizing:border-box}body{margin:0;background:#f4f7f5;color:#181d27;"
                + "font:16px/1.65 -apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif}"
                + ".top{background:#fff;border-bottom:1px solid #e3e8e5}.bar{max-width:760px;margin:0 auto;padding:14px 20px;display:flex;gap:18px;align-items:center;flex-wrap:wrap}"
                + ".brand{font-weight:700;color:#40916c;margin-right:auto}.bar a{color:#535862;text-decoration:none;font-size:14px}"
                + ".bar a.on{color:#181d27;font-weight:600}.doc{max-width:760px;margin:0 auto;padding:28px 20px 60px}"
                + ".doc h1{font-size:28px;line-height:1.2;margin:0 0 6px}.doc h2{font-size:19px;margin:28px 0 8px}"
                + ".doc p,.doc li{max-width:68ch}.meta{color:#717680;font-size:14px;margin-bottom:18px}"
                + "</style></head><body><div class=\"top\"><div class=\"bar\"><span class=\"brand\">FoodSave</span>"
                + nav + "</div></div><main class=\"doc\">"
                + (updated.isEmpty() ? "" : "<div class=\"meta\">Обновлено " + esc(updated) + "</div>")
                + body + "</main></body></html>";
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src https:")
                .body(html);
    }

    private static ResponseEntity<String> notFound() {
        return ResponseEntity.status(404).contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                .body("<!doctype html><meta charset=\"utf-8\"><title>FoodSave</title>"
                        + "<p style=\"font-family:sans-serif;padding:24px\">Документ не найден.</p>");
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
