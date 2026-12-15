package kz.foodsave.authservice.api.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Sign-in with Google / Apple. Клиент (mobile/web) сам проходит нативный
 * OAuth/OIDC flow у провайдера и присылает нам {@code idToken} (JWT).
 * Бэкенд проверяет подпись через JWKS провайдера, мапит пользователя в
 * Keycloak и выдаёт наши access/refresh токены.
 */
public final class SocialAuthDtos {
    private SocialAuthDtos() {}

    /**
     * firstName / lastName — необязательно. Apple отдаёт имя только при самом
     * первом входе и не в id_token, а отдельно — приложению нужно переслать его
     * сюда, иначе аккаунт останется «FoodSave User».
     */
    public record SocialLoginRequest(
            @NotBlank String idToken,
            @jakarta.validation.constraints.Size(max = 100) String firstName,
            @jakarta.validation.constraints.Size(max = 100) String lastName,
            /**
             * Только для Apple: authorizationCode из ответа Sign in with Apple.
             * Нужен, чтобы при удалении аккаунта отозвать доступ — требование App Store.
             */
            @jakarta.validation.constraints.Size(max = 2000) String authorizationCode
    ) {}
}
