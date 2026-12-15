package kz.foodsave.paymentservice.config;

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
        // Paylink webhook — без JWT, RSA-подпись проверяется в контроллере
        auth.requestMatchers("/api/v1/payments/webhook/**").permitAll();
        // Сюда провайдер возвращает покупателя после оплаты: сессии у браузера нет.
        auth.requestMatchers(org.springframework.http.HttpMethod.GET,
                "/api/v1/payments/return").permitAll();
        // Список способов оплаты доступен публично
        auth.requestMatchers(org.springframework.http.HttpMethod.GET,
                "/api/v1/payments/methods").permitAll();
    }
}
