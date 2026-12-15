package kz.foodsave.authservice.application;

import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.config.AuthProperties;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * Sign-in with Google / Apple.
 *
 * <p>Клиент проходит нативный OIDC-flow у провайдера и присылает {@code idToken}.
 * Здесь мы проверяем подпись по JWKS провайдера, валидируем issuer + audience
 * + срок жизни, затем get-or-create пользователя в Keycloak и выдаём наши токены
 * через token-exchange (impersonation), как и при OTP-входе.
 */
@Service
public class SocialAuthService {

    private static final Logger log = LoggerFactory.getLogger(SocialAuthService.class);

    // Google выпускает id_token и с https-issuer, и с «голым» — принимаем оба.
    private static final Set<String> GOOGLE_ISSUERS =
            Set.of("https://accounts.google.com", "accounts.google.com");

    private final KeycloakTokenService keycloak;
    private final NimbusJwtDecoder googleDecoder;
    private final NimbusJwtDecoder appleDecoder;
    private final kz.foodsave.authservice.grpc.UserProvisioningClient profiles;
    private final AppleSignInClient apple;

    public SocialAuthService(KeycloakTokenService keycloak, AuthProperties props,
                             kz.foodsave.authservice.grpc.UserProvisioningClient profiles,
                             AppleSignInClient apple) {
        this.keycloak = keycloak;
        this.profiles = profiles;
        this.apple = apple;
        AuthProperties.Social s = props.social();
        this.googleDecoder = buildDecoder(s.google(), GOOGLE_ISSUERS);
        this.appleDecoder = buildDecoder(s.apple(), Set.of(s.apple().issuer()));
    }

    /** Sign-in with Google. Возвращает наши Keycloak-токены. */
    public OtpDtos.TokenResponse loginWithGoogle(String idToken) {
        Jwt jwt = decode(googleDecoder, idToken, "google");
        requireVerifiedEmail(jwt, "google");
        String userId = keycloak.ensureUserBySocial(
                "google",
                jwt.getSubject(),
                jwt.getClaimAsString("email"),
                jwt.getClaimAsString("given_name"),
                jwt.getClaimAsString("family_name"));
        log.info("Google sign-in ok: sub={} → kc={}", jwt.getSubject(), userId);
        // Сначала решаем, можно ли войти: профиль удалённого аккаунта восстанавливаем
        // только вместе с самой учёткой, заблокированному — отказ до любых изменений.
        keycloak.activatePendingRegistration(userId);
        keycloak.reviveOrReject(userId);
        provision(userId);
        return keycloak.issueTokensForUserId(userId);
    }

    /**
     * Sign-in with Apple. Apple кладёт имя только в первый form-post, а не в
     * id_token, поэтому имя здесь не извлекаем — профиль дозаполнит клиент.
     */
    public OtpDtos.TokenResponse loginWithApple(String idToken, String firstName, String lastName) {
        return loginWithApple(idToken, firstName, lastName, null);
    }

    public OtpDtos.TokenResponse loginWithApple(String idToken, String firstName, String lastName,
                                                String authorizationCode) {
        Jwt jwt = decode(appleDecoder, idToken, "apple");
        requireVerifiedEmail(jwt, "apple");
        String userId = keycloak.ensureUserBySocial(
                "apple",
                jwt.getSubject(),
                jwt.getClaimAsString("email"),
                firstName,
                lastName);
        try {
            keycloak.fillNameIfPlaceholder(userId, firstName, lastName);
        } catch (RuntimeException e) {
            log.warn("cannot store Apple name for {}: {}", userId, e.getMessage());
        }
        log.info("Apple sign-in ok: sub={} → kc={}", jwt.getSubject(), userId);
        // Код одноразовый и живёт 5 минут: меняем сразу, храним refresh token
        // для отзыва доступа при удалении аккаунта.
        if (authorizationCode != null && !authorizationCode.isBlank()) {
            String clientId = jwt.getAudience().isEmpty() ? null : jwt.getAudience().getFirst();
            apple.exchangeCode(authorizationCode, clientId).ifPresent(refresh -> {
                try {
                    keycloak.storeAppleToken(userId, clientId, refresh);
                } catch (RuntimeException e) {
                    log.warn("cannot store Apple token for {}: {}", userId, e.getMessage());
                }
            });
        }
        // Сначала решаем, можно ли войти: профиль удалённого аккаунта восстанавливаем
        // только вместе с самой учёткой, заблокированному — отказ до любых изменений.
        keycloak.activatePendingRegistration(userId);
        keycloak.reviveOrReject(userId);
        provision(userId);
        return keycloak.issueTokensForUserId(userId);
    }

    public OtpDtos.TokenResponse loginWithApple(String idToken) {
        return loginWithApple(idToken, null, null);
    }

    /** Профиль в user-service — чтобы «Личная информация» и настройки сразу работали. */
    private void provision(String userId) {
        try {
            var u = keycloak.userById(userId);
            profiles.ensure(userId, null, u.getEmail(), "ru",
                    "FoodSave".equals(u.getFirstName()) ? null : u.getFirstName(),
                    "User".equals(u.getLastName()) ? null : u.getLastName());
        } catch (RuntimeException e) {
            log.warn("profile provisioning after social login failed for {}: {}", userId, e.getMessage());
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private static Jwt decode(NimbusJwtDecoder decoder, String idToken, String provider) {
        // Ключи провайдера качаются по сети. Сразу после перезапуска сервиса запрос к
        // Apple/Google иногда не успевает — это не «плохой токен»: пробуем ещё раз и,
        // если сеть так и не ответила, честно просим повторить вход.
        JwtException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                return decoder.decode(idToken);
            } catch (JwtException e) {
                last = e;
                if (!isNetworkFailure(e)) break;
                log.warn("{} keys not reachable (attempt {}): {}", provider, attempt, e.getMessage());
            }
        }
        if (isNetworkFailure(last)) {
            throw new FoodSaveException("SOCIAL_UNAVAILABLE",
                    "Не удалось связаться с сервисом входа. Попробуйте ещё раз");
        }
        log.warn("{} id_token rejected: {}", provider, last.getMessage());
        throw new FoodSaveException("SOCIAL_TOKEN_INVALID",
                "Не удалось подтвердить вход. Попробуйте ещё раз");
    }

    private static boolean isNetworkFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.io.IOException
                    || t instanceof org.springframework.web.client.ResourceAccessException) return true;
        }
        String message = e == null ? null : e.getMessage();
        return message != null && message.contains("I/O error");
    }

    private static void requireVerifiedEmail(Jwt jwt, String provider) {
        String email = jwt.getClaimAsString("email");
        if (email == null || email.isBlank()) {
            throw new FoodSaveException("SOCIAL_EMAIL_MISSING",
                    "No email in " + provider + " id_token");
        }
        Object verified = jwt.getClaim("email_verified");
        boolean ok = (verified instanceof Boolean b && b)
                || "true".equalsIgnoreCase(String.valueOf(verified));
        if (!ok) {
            throw new FoodSaveException("SOCIAL_EMAIL_UNVERIFIED",
                    provider + " email is not verified");
        }
    }

    private static NimbusJwtDecoder buildDecoder(AuthProperties.Social.Provider p,
                                                 Set<String> allowedIssuers) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(p.jwkSetUri()).build();
        OAuth2TokenValidator<Jwt> validators = new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(),
                new IssuerInValidator(allowedIssuers),
                new AudienceValidator(p.audiences()));
        decoder.setJwtValidator(validators);
        return decoder;
    }

    /** iss ∈ allowed (Google использует две формы issuer). */
    private record IssuerInValidator(Set<String> allowed) implements OAuth2TokenValidator<Jwt> {
        @Override
        public OAuth2TokenValidatorResult validate(Jwt jwt) {
            String iss = jwt.getIssuer() == null ? null : jwt.getIssuer().toString();
            return allowed.contains(iss)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error(
                            "invalid_issuer", "Unexpected iss: " + iss, null));
        }
    }

    /** aud должен быть одним из наших client_id у провайдера. */
    private record AudienceValidator(List<String> audiences) implements OAuth2TokenValidator<Jwt> {
        @Override
        public OAuth2TokenValidatorResult validate(Jwt jwt) {
            for (String aud : jwt.getAudience()) {
                if (audiences.contains(aud)) return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error(
                    "invalid_audience", "aud not allowed: " + jwt.getAudience(), null));
        }
    }
}
