package kz.foodsave.posservice.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * iiko adapter — iikoCloud / iikoTransport API.
 *
 * <p>Документация: <a href="https://api-ru.iiko.services">api-ru.iiko.services</a> (iikoCloud API 1).</p>
 *
 * <p><b>Только чтение меню</b>: номенклатура + stop-list. Заказы FoodSave в iiko НЕ пишем.</p>
 *
 * <p><b>Auth:</b> {@code POST /api/1/access_token { apiLogin }} → Bearer-токен (TTL ~1 ч,
 * кэшируем in-memory ~55 мин). Все остальные вызовы — {@code Authorization: Bearer <token>}.</p>
 *
 * <p><b>Credentials JSON:</b> {@code { "apiLogin": "...", "organizationId": "..." }}
 * (organizationId опционален — если пусто, берём первую организацию аккаунта).</p>
 *
 * <p><b>Цена:</b> iiko отдаёт в денежных единицах (тенге), не в тиынах — без делителя.
 * Остаток: номенклатура iiko не содержит количеств, поэтому позиции в stop-list
 * получают qty=0, остальные — DEFAULT_STOCK (в наличии).</p>
 */
@Component
public class IikoAdapter implements IPosAdapter {

    private static final Logger log = LoggerFactory.getLogger(IikoAdapter.class);
    private static final int DEFAULT_STOCK = 999;
    private static final long TOKEN_TTL_MS = 55 * 60 * 1000L;

    private final ObjectMapper mapper = new ObjectMapper();
    private static final String BAD_API_LOGIN = "Неверный API-логин";

    private final RestClient http = PosHttp.client();
    private final String baseUrl;
    private final ConcurrentHashMap<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    public IikoAdapter(@Value("${foodsave.pos.iiko.base-url:${IIKO_BASE_URL:https://api-ru.iiko.services}}") String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    @Override
    public String getName() { return "iiko"; }

    @Override
    public void verifyConnection(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        tokenCache.remove(c.apiLogin);          // проверяем ключ по-настоящему, не из кэша
        JsonNode orgs = organizations(c);
        if (orgs.isEmpty()) throw new PosException("В iiko нет доступных организаций для этого API-логина");
        if (c.organizationId != null && !c.organizationId.isBlank()) {
            for (JsonNode o : orgs) {
                if (c.organizationId.equalsIgnoreCase(o.path("id").asText(""))) return;
            }
            throw new PosException("Организация с таким ID не найдена в iiko");
        }
    }

    @Override
    public List<PosCategory> fetchCategories(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        JsonNode menu = nomenclature(c);
        List<PosCategory> out = new ArrayList<>();
        JsonNode groups = menu.path("groups");
        if (groups.isArray()) {
            for (JsonNode g : groups) {
                String id = g.path("id").asText("");
                if (id.isBlank()) continue;
                String parent = g.path("parentGroup").isNull() ? null : g.path("parentGroup").asText(null);
                out.add(new PosCategory(
                        id, parent,
                        g.path("name").asText(""),
                        g.path("order").asInt(0),
                        g.path("isDeleted").asBoolean(false)));
            }
        }
        return out;
    }

    @Override
    public List<PosMenuItem> fetchMenu(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        JsonNode menu = nomenclature(c);
        Set<String> stopped = fetchStopList(c);

        List<PosMenuItem> items = new ArrayList<>();
        JsonNode products = menu.path("products");
        if (!products.isArray()) {
            throw new PosException("iiko nomenclature: no products array");
        }
        for (JsonNode p : products) {
            String externalId = p.path("id").asText("");
            String name = p.path("name").asText("");
            if (externalId.isBlank() || name.isBlank()) continue;
            // Модификаторы и услуги в номенклатуре — не самостоятельные позиции меню.
            String type = p.path("type").asText("");
            if (!type.isBlank() && !"Dish".equalsIgnoreCase(type) && !"Good".equalsIgnoreCase(type)) continue;

            String category = p.path("parentGroup").isNull() ? null : p.path("parentGroup").asText(null);
            BigDecimal price = parsePrice(p);
            String description = nullIfBlank(p.path("description").asText(""));
            String image = parseImage(p);
            boolean hidden = p.path("isDeleted").asBoolean(false);
            int qty = stopped.contains(externalId) ? 0 : DEFAULT_STOCK;

            items.add(new PosMenuItem(
                    externalId, category, name, description,
                    price, qty, image, 0, 0, hidden, List.of()));
        }
        return items;
    }


    // ────────────────────────── iikoCloud calls ──────────────────────────

    private String accessToken(String apiLogin) {
        CachedToken cached = tokenCache.get(apiLogin);
        if (cached != null && cached.expiresAtMs > System.currentTimeMillis()) {
            return cached.token;
        }
        try {
            String body = http.post()
                    .uri(baseUrl + "/api/1/access_token")
                    .header("Content-Type", "application/json")
                    .body(json("apiLogin", apiLogin))
                    .retrieve()
                    .body(String.class);
            String token = mapper.readTree(body == null ? "{}" : body).path("token").asText("");
            if (token.isBlank()) throw PosException.auth(BAD_API_LOGIN);
            tokenCache.put(apiLogin, new CachedToken(token, System.currentTimeMillis() + TOKEN_TTL_MS));
            return token;
        } catch (HttpClientErrorException e) {
            // iikoCloud на неизвестный apiLogin отвечает 401 (иногда 400 с errorDescription)
            int code = e.getStatusCode().value();
            if (code == 400 || code == 401 || code == 403) {
                throw new PosException(PosException.Kind.AUTH, BAD_API_LOGIN, e);
            }
            throw PosHttp.translate(e, BAD_API_LOGIN);
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_API_LOGIN);
        }
    }

    private JsonNode organizations(Creds c) {
        try {
            JsonNode orgs = mapper.readTree(authedPost(c, "/api/1/organizations", "{}")).path("organizations");
            return orgs.isArray() ? orgs : mapper.createArrayNode();
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_API_LOGIN);
        }
    }

    private String resolveOrganizationId(Creds c) {
        if (c.organizationId != null && !c.organizationId.isBlank()) return c.organizationId;
        JsonNode orgs = organizations(c);
        if (!orgs.isEmpty()) return orgs.get(0).path("id").asText("");
        throw new PosException("В iiko нет доступных организаций для этого API-логина");
    }

    private JsonNode nomenclature(Creds c) {
        String orgId = resolveOrganizationId(c);
        try {
            return mapper.readTree(authedPost(c, "/api/1/nomenclature", json("organizationId", orgId)));
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_API_LOGIN);
        }
    }

    private Set<String> fetchStopList(Creds c) {
        Set<String> stopped = new HashSet<>();
        try {
            String orgId = resolveOrganizationId(c);
            String body = authedPost(c, "/api/1/stop_lists", jsonArray("organizationIds", orgId));
            JsonNode orgs = mapper.readTree(body).path("terminalGroupStopLists");
            for (JsonNode org : orgs) {
                for (JsonNode tg : org.path("items")) {
                    for (JsonNode it : tg.path("items")) {
                        String pid = it.path("productId").asText("");
                        if (!pid.isBlank()) stopped.add(pid);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("iiko stop_lists unavailable (treat all in-stock): {}", e.getMessage());
        }
        return stopped;
    }

    /**
     * POST с Bearer-токеном. Токен живёт ~1 ч, но может быть отозван раньше
     * (смена apiLogin в iikoWeb), поэтому на 401 сбрасываем кэш и повторяем один раз —
     * иначе синк партнёра падал бы до конца TTL.
     */
    private String authedPost(Creds c, String path, String body) {
        try {
            return post(path, accessToken(c.apiLogin), body);
        } catch (HttpClientErrorException.Unauthorized e) {
            log.info("iiko token rejected — refreshing and retrying {}", path);
            tokenCache.remove(c.apiLogin);
            return post(path, accessToken(c.apiLogin), body);
        }
    }

    private String post(String path, String token, String body) {
        String response = http.post()
                .uri(baseUrl + path)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .body(body)
                .retrieve()
                .body(String.class);
        return response == null ? "{}" : response;
    }

    // ────────────────────────── json helpers ──────────────────────────

    /** {@code {"field":"value"}} — значение экранируется Jackson'ом. */
    private String json(String field, String value) {
        try {
            return mapper.writeValueAsString(java.util.Map.of(field, value));
        } catch (Exception e) {
            throw new PosException("iiko: cannot build request body", e);
        }
    }

    /** {@code {"field":["value"]}}. */
    private String jsonArray(String field, String value) {
        try {
            return mapper.writeValueAsString(java.util.Map.of(field, List.of(value)));
        } catch (Exception e) {
            throw new PosException("iiko: cannot build request body", e);
        }
    }

    // ────────────────────────── parsers ──────────────────────────

    private static BigDecimal parsePrice(JsonNode product) {
        JsonNode sizePrices = product.path("sizePrices");
        if (sizePrices.isArray() && !sizePrices.isEmpty()) {
            JsonNode price = sizePrices.get(0).path("price").path("currentPrice");
            if (price.isNumber() || price.isTextual()) {
                try { return new BigDecimal(price.asText("0")); }
                catch (NumberFormatException ignored) { return BigDecimal.ZERO; }
            }
        }
        return BigDecimal.ZERO;
    }

    /** {@code imageLinks} — массив публичных URL картинок позиции (iikoWeb → фото блюда). */
    static String parseImage(JsonNode product) {
        JsonNode links = product.path("imageLinks");
        if (!links.isArray()) return null;
        for (JsonNode link : links) {
            String v = link.asText("").trim();
            if ((v.startsWith("https://") || v.startsWith("http://")) && v.length() <= 500) return v;
        }
        return null;
    }

    private Creds parseCreds(String json) {
        try {
            JsonNode n = mapper.readTree(json == null ? "{}" : json);
            String apiLogin = n.path("apiLogin").asText("").trim();
            if (apiLogin.isBlank()) throw new PosException("Укажите API-логин iiko");
            String org = n.path("organizationId").asText("").trim();
            if (org.isEmpty()) org = null;
            return new Creds(apiLogin, org);
        } catch (PosException e) { throw e; }
        catch (Exception e) { throw new PosException("Данные iiko указаны неверно", e); }
    }

    private static String nullIfBlank(String s) { return s == null || s.isBlank() ? null : s; }

    private record Creds(String apiLogin, String organizationId) {}

    private record CachedToken(String token, long expiresAtMs) {}
}
