package kz.foodsave.posservice.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Read-only adapter for iikoRMS Server API (iikoOffice / iikoCloud RMS).
 *
 * <p>This is deliberately separate from {@link IikoAdapter}: iikoCloud API
 * uses an {@code apiLogin}, while RMS Server API authenticates a dedicated RMS
 * user at {@code /resto/api/auth}. RMS credentials are never sent to iikoCloud.
 *
 * <p>Credentials JSON: {@code {"baseUrl":"https://tenant.iiko.it/resto",
 * "login":"foodsave", "password":"..."}}. The password is SHA-1 hashed
 * locally only for the legacy RMS API request; it is never logged.
 */
@Component
public class IikoRmsAdapter implements IPosAdapter {

    private static final Logger log = LoggerFactory.getLogger(IikoRmsAdapter.class);
    private static final int DEFAULT_STOCK = 999;

    private final ObjectMapper mapper = new ObjectMapper();
    private static final String BAD_LOGIN = "Неверный логин или пароль";

    private final RestClient http = PosHttp.client();

    @Override
    public String getName() {
        return "iiko-rms";
    }

    @Override
    public void verifyConnection(String credentialsJson) throws PosException {
        Creds creds = parseCreds(credentialsJson);
        withSession(creds, ignored -> null);
    }

    @Override
    public List<PosCategory> fetchCategories(String credentialsJson) throws PosException {
        Creds creds = parseCreds(credentialsJson);
        return withSession(creds, key -> {
            JsonNode groups = getJson(creds, "/api/v2/entities/products/group/list", key,
                    "includeDeleted", "false");
            if (!groups.isArray()) {
                throw new PosException("iiko RMS groups response is not an array");
            }

            List<PosCategory> result = new ArrayList<>();
            for (JsonNode group : groups) {
                String id = group.path("id").asText("");
                if (id.isBlank()) continue;
                result.add(new PosCategory(
                        id,
                        nullIfBlank(group.path("parent").asText("")),
                        group.path("name").asText(""),
                        group.path("position").asInt(0),
                        group.path("deleted").asBoolean(false)));
            }
            return result;
        });
    }

    @Override
    public List<PosMenuItem> fetchMenu(String credentialsJson) throws PosException {
        Creds creds = parseCreds(credentialsJson);
        return withSession(creds, key -> {
            JsonNode products = getJson(creds, "/api/v2/entities/products/list", key,
                    "includeDeleted", "false");
            if (!products.isArray()) {
                throw new PosException("iiko RMS products response is not an array");
            }

            List<PosMenuItem> result = new ArrayList<>();
            for (JsonNode product : products) {
                String id = product.path("id").asText("");
                String name = product.path("name").asText("");
                if (id.isBlank() || name.isBlank()) continue;

                boolean sellableType = switch (product.path("type").asText("")) {
                    case "DISH", "PREPARED", "SERVICE" -> true;
                    default -> false;
                };
                boolean hidden = product.path("deleted").asBoolean(false)
                        || !product.path("defaultIncludedInMenu").asBoolean(false)
                        || !sellableType;

                result.add(new PosMenuItem(
                        id,
                        nullIfBlank(product.path("parent").asText("")),
                        name,
                        nullIfBlank(product.path("description").asText("")),
                        decimal(product.path("defaultSalePrice")),
                        hidden ? 0 : DEFAULT_STOCK,
                        null,
                        grams(product.path("unitWeight")),
                        0,
                        hidden,
                        List.of()));
            }
            return result;
        });
    }

    private <T> T withSession(Creds creds, Function<String, T> action) {
        String key = authenticate(creds);
        try {
            return action.apply(key);
        } finally {
            logout(creds, key);
        }
    }

    private String authenticate(Creds creds) {
        try {
            String response = http.get()
                    .uri(url(creds.baseUrl(), "/api/auth", "login", creds.login(),
                            "pass", sha1(creds.password())))
                    .retrieve()
                    .body(String.class);
            String key = response == null ? "" : response.trim();
            if (key.isBlank() || !key.matches("[0-9A-Fa-f-]{20,}")) {
                // Не ключ сессии — значит по адресу не iikoServer (или он вернул страницу ошибки).
                throw new PosException("По этому адресу не отвечает сервер iiko — проверьте адрес");
            }
            return key;
        } catch (HttpClientErrorException e) {
            String text = e.getResponseBodyAsString().toLowerCase();
            if (text.contains("licen") || text.contains("лиценз")) {
                throw new PosException(PosException.Kind.AUTH,
                        "На сервере iiko нет свободной лицензии API — освободите или докупите её", e);
            }
            int code = e.getStatusCode().value();
            if (code == 400 || code == 401 || code == 403) {
                throw new PosException(PosException.Kind.AUTH, BAD_LOGIN, e);
            }
            if (code == 404) throw new PosException("По этому адресу не найден сервер iiko — проверьте адрес", e);
            throw PosHttp.translate(e, BAD_LOGIN);
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_LOGIN);
        }
    }

    private JsonNode getJson(Creds creds, String path, String key, String... queryPairs) {
        try {
            String[] pairs = new String[queryPairs.length + 2];
            pairs[0] = "key";
            pairs[1] = key;
            System.arraycopy(queryPairs, 0, pairs, 2, queryPairs.length);
            String body = http.get().uri(url(creds.baseUrl(), path, pairs)).retrieve().body(String.class);
            return mapper.readTree(body == null ? "{}" : body);
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_LOGIN);
        }
    }

    private void logout(Creds creds, String key) {
        try {
            http.get().uri(url(creds.baseUrl(), "/api/logout", "key", key)).retrieve().toBodilessEntity();
        } catch (Exception e) {
            // The server-side session expires on its own; a failed logout must not hide a valid sync result.
            log.debug("iiko RMS logout failed: {}", e.getClass().getSimpleName());
        }
    }

    private static String url(String baseUrl, String path, String... pairs) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl + path);
        for (int index = 0; index < pairs.length; index += 2) {
            builder.queryParam(pairs[index], pairs[index + 1]);
        }
        return builder.build().encode().toUriString();
    }

    private static BigDecimal decimal(JsonNode value) {
        try {
            return value.isNumber() || value.isTextual()
                    ? new BigDecimal(value.asText("0"))
                    : BigDecimal.ZERO;
        } catch (NumberFormatException ignored) {
            return BigDecimal.ZERO;
        }
    }

    /** RMS exposes unit weight in kilograms; FoodSave stores grams. */
    private static int grams(JsonNode value) {
        try {
            return decimal(value).multiply(BigDecimal.valueOf(1000))
                    .setScale(0, RoundingMode.HALF_UP).intValueExact();
        } catch (ArithmeticException ignored) {
            return 0;
        }
    }

    private static String sha1(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte item : digest) hex.append(String.format("%02x", item));
            return hex.toString();
        } catch (Exception e) {
            throw new PosException("iiko RMS password hash could not be created");
        }
    }

    private static String nullIfBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private Creds parseCreds(String json) {
        try {
            JsonNode node = mapper.readTree(json == null ? "{}" : json);
            String baseUrl = normaliseBaseUrl(node.path("baseUrl").asText(""));
            String login = node.path("login").asText("").trim();
            String password = node.path("password").asText("");
            if (login.isBlank()) throw new PosException("Укажите логин iiko");
            if (password.isBlank()) throw new PosException("Укажите пароль iiko");
            return new Creds(baseUrl, login, password);
        } catch (PosException e) {
            throw e;
        } catch (Exception e) {
            throw new PosException("Данные iiko указаны неверно");
        }
    }

    /**
     * Адрес iikoServer: {@code https://cafe.iiko.it:443} или сразу с {@code /resto}.
     * Публичность адреса проверяет {@link PosHttp} на каждом соединении.
     */
    static String normaliseBaseUrl(String input) {
        if (input == null || input.isBlank()) {
            throw new PosException("Укажите адрес сервера iiko");
        }
        java.net.URI uri;
        try {
            uri = java.net.URI.create(input.trim());
        } catch (IllegalArgumentException e) {
            throw new PosException("Адрес сервера iiko указан неверно");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new PosException(PosException.Kind.BLOCKED, "Адрес сервера iiko должен начинаться с https://");
        }
        String base = input.trim().replaceAll("/+$", "");
        return base.endsWith("/resto") ? base : base + "/resto";
    }

    private record Creds(String baseUrl, String login, String password) {}
}
