package kz.foodsave.fileservice.config;

import kz.foodsave.shared.security.BaseSecurityConfig;
import kz.foodsave.shared.security.KeycloakJwtAuthConverter;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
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
        // Сами картинки и метаданные — публичный контент: витрина боксов открыта без входа.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/files/**").permitAll();
    }
}
