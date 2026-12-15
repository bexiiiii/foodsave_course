package kz.foodsave.authservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties("foodsave.auth")
public record AuthProperties(
        Keycloak keycloak,
        Otp otp,
        Mobizon mobizon,
        Social social
) {
    public record Keycloak(String serverUrl, String realm, String adminClientId,
                           String adminClientSecret, String mobileClientId,
                           String webClientId, String webClientSecret) {}

    public record Otp(int length, Duration ttl, int maxAttemptsPerWindow,
                      Duration rateLimitWindow) {}

    public record Mobizon(String apiKey, String apiUrl) {}

    /**
     * Sign-in with Google / Apple. {@code audiences} — список допустимых
     * client_id / service_id, под которые провайдер выпускает id_token
     * (Android, iOS, Web — у каждого свой OAuth client).
     */
    public record Social(Provider google, Provider apple, AppleKey appleKey) {
        public record Provider(String issuer, String jwkSetUri, List<String> audiences) {}

        /** Ключ Sign in with Apple (.p8) — для обмена кода и отзыва доступа при удалении аккаунта. */
        public record AppleKey(String teamId, String keyId, String privateKeyPath) {}
    }
}
