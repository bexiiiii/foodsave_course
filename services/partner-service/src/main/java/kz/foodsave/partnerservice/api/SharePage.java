package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Hidden;
import kz.foodsave.partnerservice.api.dto.VenueDtos;
import kz.foodsave.partnerservice.application.VenueService;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * Страница заведения по ссылке «Поделиться». Серверная, без JS: мессенджеры
 * строят превью по og-тегам. Картинка — JPEG, иначе WhatsApp превью не покажет.
 */
@Hidden
@RestController
public class SharePage {

    private final VenueService venues;
    private final String appStoreUrl;
    private final String playStoreUrl;
    private final String androidPackage;

    public SharePage(VenueService venues,
                     @Value("${foodsave.share.app-store-url:https://foodsave.kz}") String appStoreUrl,
                     @Value("${foodsave.share.play-store-url:https://foodsave.kz}") String playStoreUrl,
                     @Value("${foodsave.app-links.android-package:}") String androidPackage) {
        this.venues = venues;
        this.androidPackage = androidPackage == null ? "" : androidPackage.trim();
        this.appStoreUrl = appStoreUrl;
        this.playStoreUrl = playStoreUrl;
    }

    @GetMapping(value = "/share/p/{id}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> partner(@PathVariable String id) {
        VenueDtos.PublicPartnerResponse p;
        try {
            UUID uuid = UUID.fromString(id);
            venues.publicPartner(uuid);
            p = venues.profile(uuid, null, null);
        } catch (IllegalArgumentException | NotFoundException e) {
            return ResponseEntity.status(404).contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                    .body("<!doctype html><meta charset=\"utf-8\"><title>FoodSave</title>"
                            + "<p style=\"font-family:sans-serif;padding:24px\">Заведение не найдено.</p>");
        }
        String title = p.name();
        String boxes = p.availableBoxes() > 0
                ? "Сейчас " + p.availableBoxes() + " " + VenueController.boxWord(p.availableBoxes()) + " со скидкой"
                  + (p.minPrice() == null ? "" : " — от " + p.minPrice().stripTrailingZeros().toPlainString() + " ₸")
                : "Боксы появляются в течение дня — включите уведомления в приложении";
        String description = boxes + ". " + (p.address() == null ? "" : p.address());
        String image = jpeg(p.coverUrl() != null ? p.coverUrl() : p.logoUrl());
        String url = venues.shareUrl(p.id());
        String deepLink = "foodsave://partner/" + p.id();

        StringBuilder h = new StringBuilder(4096);
        h.append("<!doctype html><html lang=\"ru\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(esc(title)).append(" · FoodSave</title>")
                .append("<meta name=\"description\" content=\"").append(esc(description)).append("\">")
                .append("<meta property=\"og:type\" content=\"place\">")
                .append("<meta property=\"og:site_name\" content=\"FoodSave\">")
                .append("<meta property=\"og:locale\" content=\"ru_RU\">")
                .append("<meta property=\"og:title\" content=\"").append(esc(title)).append(" — спасённая еда со скидкой\">")
                .append("<meta property=\"og:description\" content=\"").append(esc(description)).append("\">")
                .append("<meta property=\"og:url\" content=\"").append(esc(url)).append("\">");
        if (image != null) {
            h.append("<meta property=\"og:image\" content=\"").append(esc(image)).append("\">")
                    .append("<meta property=\"og:image:type\" content=\"image/jpeg\">")
                    .append("<meta name=\"twitter:card\" content=\"summary_large_image\">")
                    .append("<meta name=\"twitter:image\" content=\"").append(esc(image)).append("\">");
        }
        if (p.latitude() != null && p.longitude() != null) {
            h.append("<meta property=\"place:location:latitude\" content=\"").append(p.latitude()).append("\">")
                    .append("<meta property=\"place:location:longitude\" content=\"").append(p.longitude()).append("\">");
        }
        h.append("<meta name=\"apple-itunes-app\" content=\"app-argument=").append(esc(deepLink)).append("\">")
                .append(kz.foodsave.partnerservice.api.AppOpen.script(deepLink, androidPackage))
                .append("<style>*{box-sizing:border-box}body{margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;")
                .append("background:#f4f7f5;color:#181d27}.wrap{max-width:480px;margin:0 auto;padding:20px}")
                .append(".card{background:#fff;border-radius:20px;overflow:hidden;box-shadow:0 8px 30px rgba(24,29,39,.08)}")
                .append(".cover{width:100%;aspect-ratio:16/9;object-fit:cover;display:block;background:#dcefe3}")
                .append(".body{padding:20px}.head{display:flex;gap:14px;align-items:center}")
                .append(".logo{width:56px;height:56px;border-radius:14px;object-fit:cover;background:#f5f5f5}")
                .append("h1{font-size:22px;margin:0}.meta{color:#535862;font-size:14px;margin-top:4px}")
                .append(".badge{display:inline-block;margin:14px 0 6px;padding:6px 10px;border-radius:999px;font-size:13px;font-weight:600}")
                .append(".open{background:#dcefe3;color:#2d6a4f}.closed{background:#fee4e2;color:#b42318}")
                .append(".desc{color:#535862;line-height:1.5;margin:6px 0 18px}.btn{display:block;text-align:center;background:#40916c;color:#fff;")
                .append("text-decoration:none;font-weight:600;padding:15px;border-radius:14px;font-size:16px}")
                .append(".row{display:flex;gap:10px;margin-top:10px}.row a{flex:1;text-align:center;border:1px solid #d5d7da;border-radius:12px;")
                .append("padding:11px;color:#252b37;text-decoration:none;font-size:14px;font-weight:600}")
                .append(".foot{text-align:center;color:#a4a7ae;font-size:13px;margin-top:18px}</style></head><body><div class=\"wrap\"><div class=\"card\">");
        if (p.coverUrl() != null) h.append("<img class=\"cover\" src=\"").append(esc(jpeg(p.coverUrl()))).append("\" alt=\"\">");
        h.append("<div class=\"body\"><div class=\"head\">");
        if (p.logoUrl() != null) h.append("<img class=\"logo\" src=\"").append(esc(jpeg(p.logoUrl()))).append("\" alt=\"\">");
        h.append("<div><h1>").append(esc(title)).append("</h1><div class=\"meta\">");
        if (p.rating() != null && p.ratingCount() > 0) {
            h.append("★ ").append(p.rating().stripTrailingZeros().toPlainString()).append(" · ");
        }
        h.append(esc(p.address() == null ? "" : p.address())).append("</div></div></div>")
                .append("<span class=\"badge ").append(p.openNow() ? "open" : "closed").append("\">")
                .append(esc(p.openStatusText())).append("</span>")
                .append("<p class=\"desc\">").append(esc(boxes)).append(".</p>")
                .append("<a class=\"btn\" href=\"").append(esc(deepLink)).append("\">Открыть в приложении</a>");
        if (p.location() != null) {
            h.append("<div class=\"row\"><a href=\"").append(esc(p.location().mapLinks().twoGis())).append("\">2ГИС</a>")
                    .append("<a href=\"").append(esc(p.location().mapLinks().yandex())).append("\">Яндекс Карты</a></div>");
        }
        h.append("<div class=\"row\"><a href=\"").append(esc(appStoreUrl)).append("\">App Store</a>")
                .append("<a href=\"").append(esc(playStoreUrl)).append("\">Google Play</a></div>")
                .append("</div></div><p class=\"foot\">Спасаем еду от выброса · foodsave.kz</p></div></body></html>");
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(h.toString());
    }

    /** JPEG-копия картинки: file-service отдаёт {@code <uuid>.jpg} рядом с {@code <uuid>.webp}. */
    static String jpeg(String url) {
        if (url == null) return null;
        return url.endsWith(".webp") ? url.substring(0, url.length() - 5) + ".jpg" : url;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
