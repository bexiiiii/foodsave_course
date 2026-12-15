package kz.foodsave.authservice.application;

import kz.foodsave.authservice.config.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * Серверная часть Sign in with Apple: обмен одноразового кода на refresh token
 * и отзыв этого токена при удалении аккаунта.
 *
 * <p>App Store требует: если в приложении есть вход через Apple и удаление
 * аккаунта, при удалении доступ нужно отозвать через {@code /auth/revoke}.
 * Для этого при входе меняем authorizationCode на refresh token и храним его.</p>
 *
 * <p>client_secret — JWT, подписанный ключом из Apple Developer (.p8, ES256).
 * Ключ не задан — обмен и отзыв просто пропускаются, вход работает.</p>
 */
@Component
public class AppleSignInClient {

    private static final Logger log = LoggerFactory.getLogger(AppleSignInClient.class);
    private static final String APPLE = "https://appleid.apple.com";

    private final AuthProperties.Social.AppleKey key;
    private final WebClient http = WebClient.builder().baseUrl(APPLE).build();
    private volatile PrivateKey privateKey;

    public AppleSignInClient(AuthProperties props) {
        this.key = props.social() == null ? null : props.social().appleKey();
    }

    public boolean configured() {
        return key != null && notBlank(key.teamId()) && notBlank(key.keyId()) && notBlank(key.privateKeyPath())
                && Files.isReadable(Path.of(key.privateKeyPath()));
    }

    /** authorizationCode из приложения → refresh token Apple. Пусто — не получилось. */
    public Optional<String> exchangeCode(String authorizationCode, String clientId) {
        if (!configured() || !notBlank(authorizationCode) || !notBlank(clientId)) return Optional.empty();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret(clientId));
        form.add("code", authorizationCode);
        form.add("grant_type", "authorization_code");
        try {
            Map<?, ?> resp = http.post().uri("/auth/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve().bodyToMono(Map.class)
                    .block(Duration.ofSeconds(10));
            Object refresh = resp == null ? null : resp.get("refresh_token");
            return refresh == null ? Optional.empty() : Optional.of(refresh.toString());
        } catch (Exception e) {
            log.warn("Apple code exchange failed for {}: {}", clientId, e.getMessage());
            return Optional.empty();
        }
    }

    /** Отзыв доступа приложения к Apple ID пользователя. */
    public boolean revoke(String refreshToken, String clientId) {
        if (!configured() || !notBlank(refreshToken) || !notBlank(clientId)) return false;
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret(clientId));
        form.add("token", refreshToken);
        form.add("token_type_hint", "refresh_token");
        try {
            http.post().uri("/auth/revoke")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve().toBodilessEntity()
                    .block(Duration.ofSeconds(10));
            return true;
        } catch (Exception e) {
            log.warn("Apple token revoke failed for {}: {}", clientId, e.getMessage());
            return false;
        }
    }

    private String clientSecret(String clientId) {
        long now = System.currentTimeMillis() / 1000;
        String header = b64("{\"alg\":\"ES256\",\"kid\":\"" + key.keyId() + "\"}");
        String payload = b64("{\"iss\":\"" + key.teamId() + "\",\"iat\":" + now + ",\"exp\":" + (now + 300)
                + ",\"aud\":\"" + APPLE + "\",\"sub\":\"" + clientId + "\"}");
        try {
            Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(privateKey());
            signer.update((header + "." + payload).getBytes(StandardCharsets.US_ASCII));
            return header + "." + payload + "."
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
        } catch (Exception e) {
            throw new IllegalStateException("Cannot sign Apple client secret: " + e.getMessage(), e);
        }
    }

    private PrivateKey privateKey() throws Exception {
        PrivateKey k = privateKey;
        if (k == null) {
            String pem = Files.readString(Path.of(key.privateKeyPath()))
                    .replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            k = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
            privateKey = k;
        }
        return k;
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
