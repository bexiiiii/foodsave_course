package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Файлы привязки домена к приложению — без них ссылка «Поделиться» сначала
 * открывала сайт и только потом, по кнопке, приложение.
 *
 * <p>iOS (Universal Links) скачивает {@code /.well-known/apple-app-site-association},
 * Android (App Links) — {@code /.well-known/assetlinks.json}. Если в файле есть
 * приложение, а в приложении — этот домен, нажатие на {@code /b/{id}} и
 * {@code /p/{id}} сразу открывает приложение, минуя браузер.</p>
 *
 * <p>Пока идентификаторы приложения не заданы, отвечаем 404, а не файлом
 * с заглушкой: Apple кэширует этот файл, и неверный держался бы сутками.</p>
 */
@Hidden
@RestController
public class AppLinksController {

    /** Пути, которые должно открывать приложение. */
    private static final List<String> APP_PATHS = List.of("/b/*", "/p/*", "/ref/*");

    private final List<String> iosAppIds;
    private final String androidPackage;
    private final List<String> androidFingerprints;

    public AppLinksController(
            @Value("${foodsave.app-links.ios-app-ids:}") String iosAppIds,
            @Value("${foodsave.app-links.android-package:}") String androidPackage,
            @Value("${foodsave.app-links.android-sha256:}") String androidSha256) {
        this.iosAppIds = split(iosAppIds);
        this.androidPackage = androidPackage == null ? "" : androidPackage.trim();
        this.androidFingerprints = split(androidSha256).stream().map(String::toUpperCase).toList();
    }

    @GetMapping(value = {"/share/.well-known/apple-app-site-association", "/share/apple-app-site-association"},
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> apple() {
        if (iosAppIds.isEmpty()) return ResponseEntity.notFound().build();
        List<Map<String, Object>> components = new ArrayList<>();
        for (String path : APP_PATHS) components.add(Map.of("/", path, "comment", "FoodSave share link"));
        Map<String, Object> modern = new LinkedHashMap<>();
        modern.put("appIDs", iosAppIds);
        modern.put("components", components);
        // Для iOS 12 и старше — прежний формат: appID + paths.
        List<Map<String, Object>> details = new ArrayList<>();
        details.add(modern);
        for (String id : iosAppIds) details.add(Map.of("appID", id, "paths", APP_PATHS));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applinks", Map.of("apps", List.of(), "details", details));
        body.put("webcredentials", Map.of("apps", iosAppIds));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .body(body);
    }

    @GetMapping(value = "/share/.well-known/assetlinks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<Map<String, Object>>> android() {
        if (androidPackage.isEmpty() || androidFingerprints.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .body(List.of(Map.of(
                        "relation", List.of("delegate_permission/common.handle_all_urls"),
                        "target", Map.of(
                                "namespace", "android_app",
                                "package_name", androidPackage,
                                "sha256_cert_fingerprints", androidFingerprints))));
    }

    /** Пакет Android-приложения — для intent-ссылки на странице «Поделиться». */
    public String androidPackage() {
        return androidPackage;
    }

    private static List<String> split(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
