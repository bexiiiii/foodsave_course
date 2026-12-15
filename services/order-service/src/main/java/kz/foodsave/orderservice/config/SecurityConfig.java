package kz.foodsave.orderservice.config;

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
        // Рукопожатие WebSocket пускаем без токена: браузер не может поставить
        // Authorization на WebSocket. Токен проверяется на STOMP CONNECT
        // (StompAuthChannelInterceptor), без него соединение закрывается.
        // Если заголовок в рукопожатии есть (партнёрское приложение), он
        // по-прежнему проверяется фильтром resource server.
        auth.requestMatchers("/ws/orders", "/ws/orders/**").permitAll();
        // Гостевая корзина без JWT (токен в X-Guest-Cart-Token), остальное /api/v1/cart/** — с входом.
        auth.requestMatchers(HttpMethod.POST,   "/api/v1/cart/guest/init", "/api/v1/cart/guest/items").permitAll()
            .requestMatchers(HttpMethod.GET,    "/api/v1/cart/guest").permitAll()
            .requestMatchers(HttpMethod.PATCH,  "/api/v1/cart/guest/items/*").permitAll()
            .requestMatchers(HttpMethod.DELETE, "/api/v1/cart/guest/items/*").permitAll();
    }
}
