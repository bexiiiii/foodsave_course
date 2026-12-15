package kz.foodsave.posservice.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Poster POS adapter — строго по официальной API v3.
 *
 * <p>Документация: <a href="https://dev.joinposter.com/docs/v3/web/index">dev.joinposter.com/docs/v3/web</a></p>
 *
 * <p><b>Auth:</b> {@code ?token=ACCESS_TOKEN}. Опционально {@code account_name} — тогда
 * базовый URL: {@code https://{account_name}.joinposter.com/api/} (рекомендация Poster для v3).
 * Без {@code account_name} используется fallback {@code https://joinposter.com/api/}.</p>
 *
 * <p><b>Используемые методы (только чтение меню):</b></p>
 * <ul>
 *   <li>{@code GET menu.getCategories} — дерево категорий меню</li>
 *   <li>{@code GET menu.getProducts} (params: type=products) — список товаров и тех. карт</li>
 *   <li>{@code GET menu.getProduct} (params: product_id) — детали (для дозагрузки картинки/состава)</li>
 *   <li>{@code GET storage.getStorages} — список складов</li>
 *   <li>{@code GET storage.getStorageLeftovers} (params: storage_id) — остатки на складе</li>
 *   <li>{@code POST application.subscribeOnWebhook} — подписка на webhook (если есть application token)</li>
 *   <li>{@code GET settings.getAllSettings} — проверка токена для «Проверить связь»</li>
 * </ul>
 *
 * <p><b>Resilience:</b> 3 попытки с backoff 1s/5s/25s + circuit breaker
 * (открывается на 5 мин при failure rate ≥ 50% в окне 20 вызовов).</p>
 *
 * <p><b>Credentials JSON:</b></p>
 * <pre>
 *   { "token": "ACCESS_TOKEN", "account_name": "demo" }   // account_name — опционально
 * </pre>
 *
 * <p><b>Цена:</b> Poster хранит цены в копейках/тиынах целым числом. Делитель
 * (по умолчанию 100) задаётся через {@code foodsave.pos.poster.price-divisor}.</p>
 */
@Component
public class PosterAdapter implements IPosAdapter {

    private static final Logger log = LoggerFactory.getLogger(PosterAdapter.class);
    private static final String FALLBACK_HOST = "https://joinposter.com/api";
    /** Картинки Poster отдаёт относительным путём {@code /upload/pos_cdb_N/menu/...}; хост — joinposter.com. */
    private static final String PHOTO_HOST = "https://joinposter.com";
    private static final java.util.regex.Pattern ACCOUNT = java.util.regex.Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9-]{0,62}");
    private static final String BAD_TOKEN = "Неверный токен Poster";
    private static final int DEFAULT_STOCK = 999;

    private final ObjectMapper mapper = new ObjectMapper();
    private final RestClient http;
    private final Retry retry;
    private final CircuitBreaker circuitBreaker;
    private final BigDecimal priceDivisor;

    public PosterAdapter(@Value("${foodsave.pos.poster.price-divisor:100}") int priceDivisor) {
        this.http = PosHttp.client();
        this.priceDivisor = new BigDecimal(Math.max(1, priceDivisor));

        this.retry = RetryRegistry.of(RetryConfig.<String>custom()
                .maxAttempts(3)
                .intervalFunction(IntervalFunction.ofExponentialBackoff(Duration.ofSeconds(1), 5))
                .retryOnException(e -> e instanceof PosTransientException)
                .build()).retry("poster-http");

        this.circuitBreaker = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowSize(20)
                .failureRateThreshold(50f)
                .waitDurationInOpenState(Duration.ofMinutes(5))
                .permittedNumberOfCallsInHalfOpenState(3)
                .build()).circuitBreaker("poster");
    }

    @Override
    public String getName() { return "poster"; }

    // ────────────────────────── public adapter API ──────────────────────────

    @Override
    public List<PosCategory> fetchCategories(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        JsonNode response = callJson(c, "menu.getCategories", null);
        if (!response.isArray()) return List.of();
        List<PosCategory> out = new ArrayList<>();
        for (JsonNode n : response) {
            String id = n.path("category_id").asText("");
            if (id.isBlank()) continue;
            String parent = n.path("parent_category").asText(null);
            if (parent != null && (parent.isBlank() || "0".equals(parent))) parent = null;
            out.add(new PosCategory(
                    id,
                    parent,
                    n.path("category_name").asText(""),
                    parseInt(n.path("sort_order")),
                    n.path("category_hidden").asInt(0) != 0
            ));
        }
        return out;
    }

    @Override
    public List<PosMenuItem> fetchMenu(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        Map<String, Integer> totalStock = fetchAggregateStock(c);

        // type=products — товары + тех. карты (включая dishes). Без category_id — забираем всё.
        JsonNode products = callJson(c, "menu.getProducts", "type=products");
        if (!products.isArray()) {
            throw new PosException("Poster menu.getProducts: response is not an array");
        }
        List<PosMenuItem> items = new ArrayList<>(products.size());
        for (JsonNode n : products) {
            String externalId = n.path("product_id").asText("");
            String name = n.path("product_name").asText("");
            if (externalId.isBlank() || name.isBlank()) continue;

            BigDecimal price = parseProductPrice(n);
            // Тех. карты и товары без складского учёта в остатках не значатся — считаем «в наличии».
            int qty = Math.max(0, totalStock.getOrDefault(stockKey(n), DEFAULT_STOCK));
            String image = parsePhoto(n);
            int weight = parseWeightGrams(n);
            int kcal = parseInt(n.path("nutrition").path("calories"));
            boolean hidden = n.path("hidden").asInt(0) != 0
                    || n.path("visible").asInt(1) == 0
                    || hiddenInAllSpots(n.path("spots"));

            // menu_category_id = категория меню; если 0 — товар на «Главном экране» (без категории).
            String categoryId = n.path("menu_category_id").asText(null);
            if (categoryId == null || categoryId.isBlank() || "0".equals(categoryId)) {
                categoryId = null;
            }
            String description = nullIfBlank(n.path("product_production_description").asText(""));
            List<PosModifier> modifiers = parseModifiers(n.path("group_modifications"));

            items.add(new PosMenuItem(
                    externalId, categoryId, name, description,
                    price, qty, image, weight, kcal, hidden, modifiers));
        }
        return items;
    }

    @Override
    public void verifyConnection(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        JsonNode response = callJson(c, "settings.getAllSettings", null);
        if (response == null || response.isMissingNode() || response.isNull()) {
            throw new PosException("Poster не вернул данные аккаунта");
        }
    }

    @Override
    public boolean ensureWebhookSubscription(String credentialsJson, String callbackUrl) {
        try {
            Creds c = parseCreds(credentialsJson);
            // application.subscribeOnWebhook — POST с form-encoded body. См. документацию marketplace apps.
            String body = "url=" + URLEncoder.encode(callbackUrl, StandardCharsets.UTF_8);
            String resp = http.post()
                    .uri(buildUrl(c, "application.subscribeOnWebhook", null))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (resp == null) return false;
            JsonNode root = mapper.readTree(resp);
            return !root.has("error");
        } catch (Exception e) {
            log.warn("Poster application.subscribeOnWebhook failed: {}", e.getMessage());
            return false;
        }
    }

    // ────────────────────────── HTTP core ──────────────────────────

    /**
     * Унифицированный GET-вызов Poster API.
     * Конверты ответа:
     *   <code>{"response": [...] }</code> — успех
     *   <code>{"error": {"code": N, "message": "..."}}</code> — ошибка
     */
    private JsonNode callJson(Creds c, String method, String extraQuery) {
        String url = buildUrl(c, method, extraQuery);
        try {
            String body = retry.executeSupplier(() -> circuitBreaker.executeSupplier(() -> {
                try {
                    String s = http.get().uri(url).retrieve().body(String.class);
                    if (s == null) throw new PosTransientException("empty body");
                    return s;
                } catch (HttpServerErrorException e) {
                    throw new PosTransientException("Poster 5xx: " + e.getStatusCode(), e);
                } catch (HttpClientErrorException.TooManyRequests e) {
                    throw new PosTransientException("Poster 429 rate limit", e);
                } catch (HttpClientErrorException e) {
                    // 4xx (кроме 429) — уже наша ошибка, не повторяем
                    throw PosHttp.translate(e, BAD_TOKEN);
                } catch (ResourceAccessException e) {
                    if (PosHttp.translate(e, BAD_TOKEN).kind() == PosException.Kind.BLOCKED) {
                        throw PosHttp.translate(e, BAD_TOKEN);
                    }
                    throw new PosTransientException("Poster network: " + e.getMessage(), e);
                }
            }));
            JsonNode root = mapper.readTree(body);
            if (root.has("error")) {
                JsonNode err = root.get("error");
                int code = err.isObject() ? err.path("code").asInt(-1) : root.path("error").asInt(-1);
                // 10 — нет токена, 11 — неверный, 12 — истёк (dev.joinposter.com → Коды ошибок)
                if (code == 10 || code == 11 || code == 12) throw PosException.auth(BAD_TOKEN);
                if (code == 20 || code == 54) {
                    throw PosException.auth("У токена Poster нет доступа к меню — выдайте права в Poster");
                }
                throw new PosException("Poster вернул ошибку " + code + ": " + err.path("message").asText(""));
            }
            return root.path("response");
        } catch (PosTransientException e) {
            throw new PosException(PosException.Kind.UNREACHABLE, PosHttp.UNREACHABLE, e);
        } catch (io.github.resilience4j.circuitbreaker.CallNotPermittedException e) {
            throw new PosException(PosException.Kind.UNREACHABLE, "Poster временно недоступен, попробуйте через пару минут", e);
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_TOKEN);
        }
    }

    private static String buildUrl(Creds c, String method, String extraQuery) {
        String host = (c.accountName == null || c.accountName.isBlank())
                ? FALLBACK_HOST
                : "https://" + c.accountName + ".joinposter.com/api";
        StringBuilder sb = new StringBuilder(host).append('/').append(method)
                .append("?token=").append(URLEncoder.encode(c.token, StandardCharsets.UTF_8));
        if (extraQuery != null && !extraQuery.isBlank()) sb.append('&').append(extraQuery);
        return sb.toString();
    }

    /**
     * Остатки по всем складам сразу: {@code storage.getStorageLeftovers} без {@code storage_id}
     * отдаёт суммарный {@code ingredient_left}. Ключ — {@code ingredient_id}. Недоступны — пустая карта.
     */
    private Map<String, Integer> fetchAggregateStock(Creds c) {
        Map<String, Integer> totals = new HashMap<>();
        try {
            JsonNode leftovers = callJson(c, "storage.getStorageLeftovers", null);
            if (!leftovers.isArray()) return totals;
            for (JsonNode n : leftovers) {
                String id = n.path("ingredient_id").asText("");
                if (id.isBlank()) continue;
                double left = n.path("ingredient_left").asDouble(n.path("storage_ingredient_left").asDouble(0));
                totals.merge(id, (int) Math.floor(left), Integer::sum);
            }
        } catch (PosException e) {
            if (e.kind() == PosException.Kind.AUTH || e.kind() == PosException.Kind.BLOCKED) throw e;
            log.warn("Poster leftovers unavailable, treating items as in stock: {}", e.getMessage());
        }
        return totals;
    }

    // ────────────────────────── parsers ──────────────────────────

    private static String stockKey(JsonNode product) {
        // У dish: ingredient_id == id ингредиента (тех. карта). У обычного товара: product_id.
        String ing = product.path("ingredient_id").asText("");
        return ing.isBlank() || "0".equals(ing) ? "product:" + product.path("product_id").asText("") : ing;
    }

    /**
     * Цена товара в копейках/тиынах: {@code spots[].price} (основной формат v3),
     * либо {@code price: {"spot_id": "..."}} у тех. карт, либо {@code price: "12000"}.
     * Берём первую точку продаж, где товар виден.
     */
    BigDecimal parseProductPrice(JsonNode product) {
        String raw = null;
        JsonNode spots = product.path("spots");
        if (spots.isArray()) {
            for (JsonNode spot : spots) {
                if (spot.path("visible").asInt(1) == 0) continue;
                String v = spot.path("price").asText("");
                if (!v.isBlank()) { raw = v; break; }
            }
        }
        JsonNode price = product.path("price");
        if (raw == null && price.isObject()) {
            for (JsonNode v : price) {
                if (!v.asText("").isBlank()) { raw = v.asText(); break; }
            }
        } else if (raw == null && (price.isTextual() || price.isNumber())) {
            raw = price.asText();
        }
        if (raw == null || raw.isBlank()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(raw.trim()).divide(priceDivisor, 2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    /** Цена модификации тех. карты — уже в деньгах (99.99), без делителя. */
    private static BigDecimal parseMoney(JsonNode v) {
        if (!(v.isNumber() || v.isTextual()) || v.asText("").isBlank()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(v.asText().trim()).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static boolean hiddenInAllSpots(JsonNode spots) {
        if (!spots.isArray() || spots.isEmpty()) return false;
        for (JsonNode spot : spots) {
            if (spot.path("visible").asInt(1) != 0) return false;
        }
        return true;
    }

    /**
     * {@code photo_origin} (оригинал) или {@code photo} — относительный путь {@code /upload/...};
     * публично доступен на joinposter.com. Абсолютный URL берём как есть, только https.
     */
    static String parsePhoto(JsonNode product) {
        for (String f : new String[]{"photo_origin", "photo"}) {
            JsonNode node = product.path(f);
            String v = node.isNull() ? "" : node.asText("").trim();
            if (v.isBlank() || "null".equals(v)) continue;
            String url;
            if (v.startsWith("https://")) url = v;
            else if (v.startsWith("http://")) url = "https://" + v.substring("http://".length());
            else if (v.startsWith("//")) url = "https:" + v;
            else url = PHOTO_HOST + (v.startsWith("/") ? v : "/" + v);
            if (url.length() <= 500) return url;
        }
        return null;
    }

    private static int parseWeightGrams(JsonNode product) {
        for (String f : new String[]{"weight_value", "out", "weight"}) {
            int v = parseInt(product.path(f));
            if (v > 0) return v;
        }
        return Math.max(0, parseInt(product.path("nutrition").path("weight")));
    }

    private static int parseInt(JsonNode n) {
        if (n.isMissingNode() || n.isNull()) return 0;
        if (n.isNumber()) return n.asInt(0);
        if (n.isTextual()) {
            try { return (int) Math.round(Double.parseDouble(n.asText("0"))); }
            catch (NumberFormatException e) { return 0; }
        }
        return 0;
    }

    private List<PosModifier> parseModifiers(JsonNode mods) {
        if (!mods.isArray() || mods.isEmpty()) return List.of();
        List<PosModifier> out = new ArrayList<>();
        for (JsonNode m : mods) {
            String groupId = m.path("dish_modification_group_id").asText("");
            if (groupId.isBlank()) continue;
            if (m.path("is_deleted").asInt(0) != 0) continue;
            String groupName = m.path("name").asText("");
            int min = parseInt(m.path("num_min"));
            int max = parseInt(m.path("num_max"));
            JsonNode opts = m.path("modifications");
            List<PosModifier.Option> options = new ArrayList<>();
            if (opts.isArray()) {
                for (JsonNode o : opts) {
                    options.add(new PosModifier.Option(
                            o.path("dish_modification_id").asText(""),
                            o.path("name").asText(""),
                            parseMoney(o.path("price"))
                    ));
                }
            }
            out.add(new PosModifier(groupId, groupName, min > 0, min, max, options));
        }
        return out;
    }

    private Creds parseCreds(String credentialsJson) {
        try {
            JsonNode n = mapper.readTree(credentialsJson == null ? "{}" : credentialsJson);
            String token = n.path("token").asText("");
            if (token.isBlank()) throw new PosException("Укажите токен Poster");
            String account = n.path("account_name").asText("").trim();
            if (account.isEmpty()) account = null;
            else if (!ACCOUNT.matcher(account).matches()) {
                throw new PosException(PosException.Kind.BLOCKED, "Аккаунт Poster: только латиница, цифры и дефис");
            }
            return new Creds(token.trim(), account);
        } catch (PosException e) { throw e; }
        catch (Exception e) { throw new PosException("Данные Poster указаны неверно", e); }
    }

    private static String nullIfBlank(String s) { return s == null || s.isBlank() ? null : s; }

    private record Creds(String token, String accountName) {}

    /** Маркер для transient-ошибок (5xx, 429, network) — повторяемых. */
    static class PosTransientException extends RuntimeException {
        PosTransientException(String m) { super(m); }
        PosTransientException(String m, Throwable t) { super(m, t); }
    }
}
