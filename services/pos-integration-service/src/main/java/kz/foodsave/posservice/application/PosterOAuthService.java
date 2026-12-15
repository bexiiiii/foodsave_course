package kz.foodsave.posservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Установка приложения FoodSave в аккаунт Poster по OAuth2.
 *
 * <p>Флоу ровно как в документации Poster (dev.joinposter.com/docs/v3/start/authApi):</p>
 * <ol>
 *   <li>заведение уходит на {@code https://joinposter.com/api/auth?application_id=…&redirect_uri=…&response_type=code};</li>
 *   <li>Poster возвращает его на {@code redirect_uri?code=…&account=…};</li>
 *   <li>мы меняем {@code code} на токен: POST form-data на
 *       {@code https://{account}.joinposter.com/api/v2/auth/access_token}.</li>
 * </ol>
 *
 * <p>Токен живёт два года и выглядит как {@code 861052:02391570ff…} — номер аккаунта
 * и хеш. Чистый хеш без номера — это application_secret, им API не открывается.</p>
 */
@Service
public class PosterOAuthService {

    private static final Logger log = LoggerFactory.getLogger(PosterOAuthService.class);

    /** Логин аккаунта уходит в имя хоста, поэтому принимаем только безопасные символы. */
    private static final Pattern ACCOUNT = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9-]{0,62}");

    private final RestClient http = kz.foodsave.posservice.adapter.PosHttp.client();
    private final ObjectMapper mapper = new ObjectMapper();
    private final String applicationId;
    private final String applicationSecret;
    private final String redirectUri;

    public PosterOAuthService(
            @Value("${foodsave.pos.poster.application-id:}") String applicationId,
            @Value("${foodsave.pos.poster.application-secret:}") String applicationSecret,
            @Value("${foodsave.pos.poster.redirect-uri:}") String redirectUri) {
        this.applicationId = applicationId == null ? "" : applicationId.trim();
        this.applicationSecret = applicationSecret == null ? "" : applicationSecret.trim();
        this.redirectUri = redirectUri == null ? "" : redirectUri.trim();
    }

    /** Настроено ли приложение: без application_id и secret установка невозможна. */
    public boolean configured() {
        return !applicationId.isBlank() && !applicationSecret.isBlank() && !redirectUri.isBlank();
    }

    /**
     * Ссылка первого шага. {@code account} необязателен — если заведение знает свой
     * логин, Poster не будет спрашивать, в какой аккаунт ставить приложение.
     */
    public String authorizeUrl(String account) {
        requireConfigured();
        String host = account == null || account.isBlank()
                ? "https://joinposter.com"
                : "https://" + requireValidAccount(account) + ".joinposter.com";
        return host + "/api/auth"
                + "?application_id=" + enc(applicationId)
                + "&redirect_uri=" + enc(redirectUri)
                + "&response_type=code";
    }

    /** Результат установки: токен для API и номер аккаунта, который его выдал. */
    public record Installation(String accessToken, String accountName, String accountNumber,
                               String companyName, String ownerEmail) {}

    /** Шаг 3: меняем одноразовый code на access_token заведения. */
    public Installation exchangeCode(String account, String code) {
        requireConfigured();
        String acc = requireValidAccount(account);
        if (code == null || code.isBlank()) {
            throw new FoodSaveException("POSTER_BAD_CODE", "Poster не передал код авторизации");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("application_id", applicationId);
        form.add("application_secret", applicationSecret);
        form.add("grant_type", "authorization_code");
        form.add("redirect_uri", redirectUri);
        form.add("code", code.trim());

        String body;
        try {
            body = http.post()
                    .uri("https://" + acc + ".joinposter.com/api/v2/auth/access_token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException | kz.foodsave.posservice.adapter.PosException e) {
            log.warn("Poster access_token request failed for account {}: {}", acc, e.getMessage());
            throw new FoodSaveException("POSTER_UNAVAILABLE", "Poster не ответил на запрос токена");
        }

        JsonNode json;
        try {
            json = mapper.readTree(body == null ? "" : body);
        } catch (Exception e) {
            throw new FoodSaveException("POSTER_BAD_RESPONSE", "Poster вернул неразборчивый ответ");
        }
        // Ошибку Poster отдаёт двумя разными формами: плоской и вложенной в "error".
        String error = json.path("error_message").asText(json.path("error").path("message").asText(""));
        if (!error.isBlank() || !json.hasNonNull("access_token")) {
            log.warn("Poster refused the code for account {}: {}", acc, error);
            throw new FoodSaveException("POSTER_AUTH_FAILED",
                    error.isBlank() ? "Poster не выдал токен доступа" : error);
        }
        return new Installation(
                json.get("access_token").asText(),
                acc,
                json.path("account_number").asText(null),
                json.path("ownerInfo").path("company_name").asText(null),
                json.path("ownerInfo").path("email").asText(null));
    }

    /** Credentials в том виде, в каком их ждёт {@code PosterAdapter}. */
    public String credentialsJson(Installation installation) {
        com.fasterxml.jackson.databind.node.ObjectNode node = mapper.createObjectNode();
        node.put("token", installation.accessToken());
        node.put("account_name", installation.accountName());
        return node.toString();
    }

    private void requireConfigured() {
        if (!configured()) {
            throw new FoodSaveException("POSTER_APP_NOT_CONFIGURED",
                    "Приложение Poster не настроено: нужны application_id, application_secret и redirect_uri");
        }
    }

    private static String requireValidAccount(String account) {
        String acc = account == null ? "" : account.trim();
        if (!ACCOUNT.matcher(acc).matches()) {
            throw new FoodSaveException("POSTER_BAD_ACCOUNT", "Некорректный логин аккаунта Poster");
        }
        return acc;
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
