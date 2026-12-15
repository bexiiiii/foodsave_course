package kz.foodsave.gateway.api;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Map;
import java.util.Set;

@RestController
public class DocsController {

    private static final String[] SERVICES = {
            "auth",
            "user",
            "partner",
            "menu",
            "pos",
            "box",
            "order",
            "payment",
            "notification",
            "geo",
            "review",
            "loyalty",
            "analytics",
            "commission",
            "file",
            "advertising",
            "cart",
            "support",
            "admin-platform"
    };

    private static final Set<String> SERVICE_SET = Set.of(SERVICES);
    private static final Feature[] FEATURES = {
            new Feature("Notifications", "notification", "GET /api/v1/me/notifications", "List and read status"),
            new Feature("Push devices", "notification", "POST /api/v1/notifications/devices", "Register FCM token"),
            new Feature("Filters", "box", "GET /api/v1/boxes/filters", "Available box filters"),
            new Feature("My requests", "support", "GET /api/v1/support/tickets", "Customer support tickets"),
            new Feature("Settings", "user", "GET /api/v1/me/notification-preferences", "Notification preferences"),
            new Feature("Onboarding", "partner", "POST /api/v1/partners/register", "Partner application"),
            new Feature("Contact support", "user", "GET /api/v1/support/help-center", "Help center contacts"),
            new Feature("Payment", "payment", "GET /api/v1/me/payment-methods", "Saved payment methods"),
            new Feature("Bonus program", "loyalty", "GET /api/v1/loyalty/score", "Score, level, and bonus progress"),
            new Feature("Referral", "loyalty", "GET /api/v1/loyalty/referral", "Referral code and stats"),
            new Feature("Checkout", "cart", "POST /api/v1/cart/checkout", "Create order from cart"),
            new Feature("Geo and map", "geo", "GET /api/v1/geo/partners/nearby", "PostGIS; OpenStreetMap + MapLibre"),
            new Feature("Geocoding", "geo", "GET /api/v1/geo/geocode", "OpenStreetMap Nominatim"),
            new Feature("Pickup routes", "geo", "GET /api/v1/geo/route", "OSRM walking and driving duration")
    };

    @GetMapping(value = {"/docs", "/docs/"}, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> index() {
        StringBuilder html = new StringBuilder(8192);
        html.append("""
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>FoodSave API Docs</title>
                  <style>
                    body{font-family:system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;margin:32px;line-height:1.45;color:#17202a}
                    h1{font-size:28px;margin:0 0 8px}
                    p{margin:0 0 22px;color:#4a5568}
                    h2{font-size:20px;margin:30px 0 12px}
                    ul{columns:3;list-style:none;padding:0;margin:0}
                    li{break-inside:avoid;margin:0 0 10px}
                    table{border-collapse:collapse;width:100%;font-size:14px}
                    th,td{border-bottom:1px solid #dbe3ea;padding:10px 8px;text-align:left;vertical-align:top}
                    th{background:#f8fafc;color:#334155}
                    a{color:#075985;text-decoration:none}
                    a:hover{text-decoration:underline}
                    code{background:#f1f5f9;border-radius:4px;padding:2px 5px}
                    .note{margin-top:14px;font-size:14px}
                    @media (max-width:800px){ul{columns:1}body{margin:20px}.table-wrap{overflow-x:auto}}
                  </style>
                </head>
                <body>
                  <h1>FoodSave API Docs</h1>
                  <p>Open a service Swagger UI. The <code>&lt;service&gt;</code> placeholder must be replaced with a real service name.</p>
                  <h2>Services</h2>
                  <ul>
                """);
        for (String service : SERVICES) {
            html.append("<li><a href=\"/docs/")
                    .append(service)
                    .append("/swagger-ui/index.html?url=/docs/")
                    .append(service)
                    .append("/v3/api-docs\">")
                    .append(service)
                    .append("</a></li>");
        }
        html.append("""
                  </ul>
                  <h2>Feature API map</h2>
                  <div class="table-wrap">
                    <table>
                      <thead><tr><th>Feature</th><th>Swagger</th><th>Primary endpoint</th><th>Purpose</th></tr></thead>
                      <tbody>
                """);
        for (Feature feature : FEATURES) {
            String docsUrl = "/docs/" + feature.service()
                    + "/swagger-ui/index.html?url=/docs/" + feature.service() + "/v3/api-docs";
            html.append("<tr><td>").append(feature.name())
                    .append("</td><td><a href=\"").append(docsUrl).append("\">")
                    .append(feature.service()).append("</a></td><td><code>")
                    .append(feature.endpoint()).append("</code></td><td>")
                    .append(feature.purpose()).append("</td></tr>");
        }
        html.append("""
                      </tbody>
                    </table>
                  </div>
                  <p class="note">Maps are rendered by MapLibre using OpenStreetMap data. Address search uses the geo-service Nominatim endpoint with a 24-hour cache; public Nominatim is not used for autocomplete.</p>
                </body>
                </html>
                """);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html.toString());
    }

    @GetMapping("/docs/<service>/swagger-ui/index.html")
    public ResponseEntity<Void> placeholderSwaggerRedirect() {
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, "/docs")
                .build();
    }

    @GetMapping("/docs/<service>/v3/api-docs")
    public ResponseEntity<Void> placeholderApiDocsRedirect() {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/docs"))
                .build();
    }

    @GetMapping(value = "/docs/{service}/swagger-ui/swagger-initializer.js", produces = "text/javascript")
    public ResponseEntity<String> swaggerInitializer(@PathVariable String service) {
        if (!SERVICE_SET.contains(service)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        String configUrl = "/docs/" + service + "/v3/api-docs/swagger-config";
        String js = """
                window.onload = function() {
                  window.ui = SwaggerUIBundle({
                    configUrl: "%s",
                    dom_id: '#swagger-ui',
                    deepLinking: true,
                    presets: [
                      SwaggerUIBundle.presets.apis,
                      SwaggerUIStandalonePreset
                    ],
                    plugins: [
                      SwaggerUIBundle.plugins.DownloadUrl
                    ],
                    layout: "StandaloneLayout",
                    validatorUrl: ""
                  });
                };
                """.formatted(configUrl);
        return ResponseEntity.ok()
                .contentType(MediaType.valueOf("text/javascript"))
                .body(js);
    }

    @GetMapping(value = "/docs/{service}/v3/api-docs/swagger-config", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> swaggerConfig(@PathVariable String service) {
        if (!SERVICE_SET.contains(service)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        String base = "/docs/" + service;
        return ResponseEntity.ok(Map.of(
                "configUrl", base + "/v3/api-docs/swagger-config",
                "url", base + "/v3/api-docs",
                "oauth2RedirectUrl", base + "/swagger-ui/oauth2-redirect.html",
                "validatorUrl", ""
        ));
    }

    private record Feature(String name, String service, String endpoint, String purpose) {
    }
}
