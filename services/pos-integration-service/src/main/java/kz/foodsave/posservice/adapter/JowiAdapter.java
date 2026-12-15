package kz.foodsave.posservice.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Jowi POS adapter — api.jowi.club v001.
 *
 * Credentials JSON: {"apiKey":"...", "restaurantId":"..."}
 *
 * Используем:
 *   GET /v001/restaurants/{restaurantId}/categories?api_key=...
 *   GET /v001/restaurants/{restaurantId}/dishes?api_key=...
 */
@Component
public class JowiAdapter implements IPosAdapter {

    private static final Logger log = LoggerFactory.getLogger(JowiAdapter.class);
    private static final String BASE_URL = "https://api.jowi.club/v001";

    private final ObjectMapper mapper = new ObjectMapper();
    private static final String BAD_KEY = "Неверный API-ключ или ID ресторана Jowi";

    private final RestClient http = PosHttp.client();

    @Override
    public String getName() { return "jowi"; }

    @Override
    public List<PosMenuItem> fetchMenu(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        try {
            String body = http.get()
                    .uri(BASE_URL + "/restaurants/{id}/dishes?api_key={key}", c.restaurantId, c.apiKey)
                    .retrieve()
                    .body(String.class);
            JsonNode root = mapper.readTree(body == null ? "{}" : body);
            JsonNode dishes = root.path("dishes");
            if (!dishes.isArray()) throw new PosException("Jowi: unexpected response (no dishes array)");
            List<PosMenuItem> items = new ArrayList<>();
            for (JsonNode n : dishes) {
                String externalId = n.path("id").asText("");
                String name = n.path("title").asText("");
                String category = n.path("category_id").asText(null);
                BigDecimal price = parsePrice(n.path("price"));
                int qty = parseStock(n.path("quantity"));
                if (!externalId.isBlank() && !name.isBlank()) {
                    items.add(new PosMenuItem(externalId, name, category, price, qty));
                }
            }
            return items;
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_KEY);
        }
    }

    @Override
    public void verifyConnection(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        String body;
        try {
            body = http.get()
                    .uri(BASE_URL + "/restaurants/{id}?api_key={key}", c.restaurantId, c.apiKey)
                    .retrieve()
                    .body(String.class);
        } catch (Exception e) {
            log.debug("Jowi test connection failed: {}", e.getMessage());
            throw PosHttp.translate(e, BAD_KEY);
        }
        if (body == null || body.contains("\"error\"")) throw PosException.auth(BAD_KEY);
    }

    private Creds parseCreds(String json) {
        try {
            JsonNode n = mapper.readTree(json == null ? "{}" : json);
            String apiKey = n.path("apiKey").asText("").trim();
            String restaurantId = n.path("restaurantId").asText("").trim();
            if (apiKey.isBlank() || restaurantId.isBlank()) {
                throw new PosException("Укажите API-ключ и ID ресторана Jowi");
            }
            return new Creds(apiKey, restaurantId);
        } catch (PosException e) { throw e; }
        catch (Exception e) { throw new PosException("Данные Jowi указаны неверно", e); }
    }

    private static BigDecimal parsePrice(JsonNode v) {
        if (v.isMissingNode() || v.isNull()) return BigDecimal.ZERO;
        if (v.isNumber() || v.isTextual()) return new BigDecimal(v.asText("0"));
        return BigDecimal.ZERO;
    }

    private static int parseStock(JsonNode v) {
        if (v.isMissingNode() || v.isNull()) return 0;
        return v.asInt(0);
    }

    private record Creds(String apiKey, String restaurantId) {}
}
