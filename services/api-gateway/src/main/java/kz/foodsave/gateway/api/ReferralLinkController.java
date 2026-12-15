package kz.foodsave.gateway.api;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReferralLinkController {

    @GetMapping(value = "/ref/{code:[A-Za-z0-9]{4,16}}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> openReferral(@PathVariable String code) {
        String deepLink = "foodsave://ref/" + code;
        String html = """
                <!doctype html>
                <html lang="ru">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width,initial-scale=1">
                  <title>FoodSave</title>
                  <style>
                    body{font-family:system-ui,sans-serif;display:grid;place-items:center;min-height:100vh;margin:0;background:#f7f8f5;color:#172018}
                    main{text-align:center;padding:24px}a{display:inline-block;margin-top:16px;padding:12px 20px;background:#176b3a;color:white;text-decoration:none;border-radius:8px}
                  </style>
                </head>
                <body><main><h1>FoodSave</h1><p>Открываем приглашение в приложении.</p>
                <a href="%s">Открыть FoodSave</a></main>
                <script>window.location.replace('%s');</script></body></html>
                """.formatted(deepLink, deepLink);
        return ResponseEntity.ok()
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'")
                .body(html);
    }
}
