package kz.foodsave.posservice.config;

import kz.foodsave.shared.security.BaseSecurityConfig;
import kz.foodsave.shared.security.KeycloakJwtAuthConverter;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

@Configuration
@EnableMethodSecurity
public class SecurityConfig extends BaseSecurityConfig {

    public SecurityConfig(KeycloakJwtAuthConverter conv) { super(conv); }

    @Override
    protected void configureAuthorization(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        // POS webhooks: подпись проверяется в контроллере, JWT не требуется.
        auth.requestMatchers("/api/v1/pos/webhooks/**").permitAll();
        // Возврат из Poster открывается в браузере кассира — токена FoodSave там нет.
        auth.requestMatchers("/api/v1/pos/poster/callback").permitAll();
        // Приложение в кассе присылает подпись Poster вместо JWT — её проверяет сервис.
        auth.requestMatchers("/api/v1/pos/poster/app/**").permitAll();
    }
}
