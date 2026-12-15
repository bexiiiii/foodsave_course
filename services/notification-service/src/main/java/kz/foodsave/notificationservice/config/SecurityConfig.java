package kz.foodsave.notificationservice.config;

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
        // Реклама и сторис (бывший advertising-service). Главный экран приложения
        // открывается и до входа: гость должен видеть сторис и баннеры, иначе лента
        // пустая ровно до логина.
        auth.requestMatchers(org.springframework.http.HttpMethod.GET,
                "/api/v1/stories",
                "/api/v1/ads/banners").permitAll();
    }
}
