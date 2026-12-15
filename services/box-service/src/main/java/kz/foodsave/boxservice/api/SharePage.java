package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Hidden;
import kz.foodsave.boxservice.application.BoxService;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxStatus;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

/**
 * Страница, которая открывается по ссылке «Поделиться».
 *
 * <p>Мессенджеры строят превью по og-тегам, поэтому страница отдаётся
 * сервером целиком, без JS. Картинка — JPEG: WhatsApp не показывает
 * превью в WebP. Человек с приложением сразу уходит в него по
 * {@code foodsave://box/{id}}, без приложения — видит бокс и кнопку.</p>
 */
@Hidden
@RestController
public class SharePage {

    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final BoxService boxes;
    private final String webBase;
    private final String appStoreUrl;
    private final String playStoreUrl;
    private final String androidPackage;

    public SharePage(BoxService boxes,
                     @Value("${foodsave.share.web-base:https://foodsave.kz}") String webBase,
                     @Value("${foodsave.share.app-store-url:https://foodsave.kz}") String appStoreUrl,
                     @Value("${foodsave.share.play-store-url:https://foodsave.kz}") String playStoreUrl,
                     @Value("${foodsave.app-links.android-package:}") String androidPackage) {
        this.boxes = boxes;
        this.androidPackage = androidPackage == null ? "" : androidPackage.trim();
        this.webBase = webBase.replaceAll("/+$", "");
        this.appStoreUrl = appStoreUrl;
        this.playStoreUrl = playStoreUrl;
    }

    @GetMapping(value = "/share/b/{id}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> box(@PathVariable String id) {
        Box b;
        try {
            b = boxes.byId(UUID.fromString(id));
        } catch (IllegalArgumentException | NotFoundException e) {
            return ResponseEntity.status(404).contentType(MediaType.TEXT_HTML)
                    .body(page("Бокс не найден", "Возможно, ссылка устарела. Загляните в FoodSave — там много других боксов.",
                            null, webBase, "foodsave://home", null, null, null));
        }
        boolean available = b.getStatus() == BoxStatus.AVAILABLE && !b.isHidden()
                && b.getPickupWindowEnd() != null && b.getPickupWindowEnd().isAfter(Instant.now());
        String price = b.getPrice().setScale(0, RoundingMode.HALF_UP).toPlainString();
        String partner = b.getPartnerNameDenorm();
        String title = b.getTitle() + " — " + price + " ₸";
        String description = available
                ? (partner == null ? "" : "«" + partner + "». ") + "Заберите " + pickupText(b) + ". Спасите еду вместе с FoodSave."
                : "Этот бокс уже разобрали. В FoodSave каждый день появляются новые — посмотрите, что есть рядом.";
        String old = b.getOriginalPrice() == null ? null
                : b.getOriginalPrice().setScale(0, RoundingMode.HALF_UP).toPlainString();
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(page(title, description, ogImage(b), webBase + "/b/" + b.getId(),
                        "foodsave://box/" + b.getId(), partner, available ? price : null, available ? old : null));
    }

    /** «сегодня до 23:00», «завтра с 10:00 до 12:00». */
    static String pickupText(Box b) {
        if (b.getPickupWindowEnd() == null) return "в окно выдачи";
        ZonedDateTime end = b.getPickupWindowEnd().atZone(KZ);
        ZonedDateTime start = b.getPickupWindowStart() == null ? null : b.getPickupWindowStart().atZone(KZ);
        ZonedDateTime now = ZonedDateTime.now(KZ);
        // День называем по началу окна, если оно ещё впереди: окно 10:00–02:00
        // — это «сегодня с 10:00 до 02:00», а не «завтра».
        boolean upcoming = start != null && start.isAfter(now);
        LocalDate day = (upcoming ? start : end).toLocalDate();
        String dayWord = day.equals(now.toLocalDate()) ? "сегодня"
                : day.equals(now.toLocalDate().plusDays(1)) ? "завтра"
                : day.format(DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("ru")));
        if (!upcoming) return dayWord + " до " + end.format(HH_MM);
        return dayWord + " с " + start.format(HH_MM) + " до " + end.format(HH_MM);
    }

    /** JPEG-копия первой картинки бокса (file-service перекодирует .webp → .jpg). */
    static String ogImage(Box b) {
        String url = b.getImageUrls().isEmpty() ? b.getImageUrl() : b.getImageUrls().getFirst();
        if (url == null) return null;
        return url.endsWith(".webp") ? url.substring(0, url.length() - 5) + ".jpg" : url;
    }

    private String page(String title, String description, String image, String url, String deepLink,
                        String partner, String price, String oldPrice) {
        String t = esc(title);
        String d = esc(description);
        StringBuilder h = new StringBuilder(4096);
        h.append("<!doctype html><html lang=\"ru\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(t).append(" · FoodSave</title>")
                .append("<meta name=\"description\" content=\"").append(d).append("\">")
                .append("<meta property=\"og:type\" content=\"product\">")
                .append("<meta property=\"og:site_name\" content=\"FoodSave\">")
                .append("<meta property=\"og:locale\" content=\"ru_RU\">")
                .append("<meta property=\"og:title\" content=\"").append(t).append("\">")
                .append("<meta property=\"og:description\" content=\"").append(d).append("\">")
                .append("<meta property=\"og:url\" content=\"").append(esc(url)).append("\">");
        if (image != null) {
            h.append("<meta property=\"og:image\" content=\"").append(esc(image)).append("\">")
                    .append("<meta property=\"og:image:type\" content=\"image/jpeg\">")
                    .append("<meta property=\"og:image:alt\" content=\"").append(t).append("\">")
                    .append("<meta name=\"twitter:card\" content=\"summary_large_image\">")
                    .append("<meta name=\"twitter:image\" content=\"").append(esc(image)).append("\">");
        }
        h.append("<meta name=\"twitter:title\" content=\"").append(t).append("\">")
                .append("<meta name=\"twitter:description\" content=\"").append(d).append("\">")
                .append("<meta name=\"apple-itunes-app\" content=\"app-argument=").append(esc(deepLink)).append("\">")
                .append(AppOpen.script(deepLink, androidPackage))
                .append("<style>")
                .append("*{box-sizing:border-box}body{margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;")
                .append("background:#f4f7f5;color:#181d27}.wrap{max-width:480px;margin:0 auto;padding:20px}")
                .append(".card{background:#fff;border-radius:20px;overflow:hidden;box-shadow:0 8px 30px rgba(24,29,39,.08)}")
                .append(".img{width:100%;aspect-ratio:4/3;object-fit:cover;display:block;background:#dcefe3}")
                .append(".body{padding:20px}.brand{color:#40916c;font-weight:700;font-size:14px;letter-spacing:.02em}")
                .append("h1{font-size:22px;line-height:1.25;margin:8px 0 6px}.partner{color:#535862;font-size:15px;margin:0 0 12px}")
                .append(".price{display:flex;gap:10px;align-items:baseline;margin:0 0 12px}.now{font-size:26px;font-weight:700;color:#40916c}")
                .append(".old{color:#a4a7ae;text-decoration:line-through}.desc{color:#535862;line-height:1.5;margin:0 0 20px}")
                .append(".btn{display:block;text-align:center;background:#40916c;color:#fff;text-decoration:none;font-weight:600;")
                .append("padding:15px;border-radius:14px;font-size:16px}.stores{display:flex;gap:10px;margin-top:10px}")
                .append(".stores a{flex:1;text-align:center;border:1px solid #d5d7da;border-radius:12px;padding:11px;color:#252b37;")
                .append("text-decoration:none;font-size:14px;font-weight:600}.foot{text-align:center;color:#a4a7ae;font-size:13px;margin-top:18px}")
                .append("</style></head><body><div class=\"wrap\"><div class=\"card\">");
        if (image != null) {
            h.append("<img class=\"img\" src=\"").append(esc(image)).append("\" alt=\"").append(t).append("\">");
        }
        h.append("<div class=\"body\"><div class=\"brand\">FoodSave</div><h1>").append(t).append("</h1>");
        if (partner != null) h.append("<p class=\"partner\">").append(esc(partner)).append("</p>");
        if (price != null) {
            h.append("<div class=\"price\"><span class=\"now\">").append(esc(price)).append(" ₸</span>");
            if (oldPrice != null) h.append("<span class=\"old\">").append(esc(oldPrice)).append(" ₸</span>");
            h.append("</div>");
        }
        h.append("<p class=\"desc\">").append(d).append("</p>")
                .append("<a class=\"btn\" href=\"").append(esc(deepLink)).append("\">Открыть в приложении</a>")
                .append("<div class=\"stores\"><a href=\"").append(esc(appStoreUrl)).append("\">App Store</a>")
                .append("<a href=\"").append(esc(playStoreUrl)).append("\">Google Play</a></div>")
                .append("</div></div><p class=\"foot\">Спасаем еду от выброса · foodsave.kz</p></div></body></html>");
        return h.toString();
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
