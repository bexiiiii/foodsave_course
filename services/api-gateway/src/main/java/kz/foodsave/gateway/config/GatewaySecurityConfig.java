package kz.foodsave.gateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Configuration
@EnableWebFluxSecurity
public class GatewaySecurityConfig {

    @Bean
    public SecurityWebFilterChain gatewaySecurityFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers(
                                "/actuator/**",
                                "/ref/**",
                                "/docs/**",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/api/v1/public/**",
                                "/api/v1/auth/otp/send",
                                "/api/v1/auth/otp/verify",
                                "/api/v1/auth/login",
                                "/api/v1/files/**",
                                "/api/v1/auth/register",
                                "/api/v1/auth/register/resend",
                                "/api/v1/auth/register/verify",
                                "/api/v1/auth/password/reset/request",
                                "/api/v1/auth/password/reset/confirm",
                                "/api/v1/auth/token/refresh",
                                "/api/v1/auth/social/google",
                                "/api/v1/auth/social/apple",
                                // Product analytics begins before registration. The route is
                                // rate-limited separately and accepts no PII from the client.
                                "/api/v1/events",
                                "/api/v1/cart/guest/**",
                                "/api/v1/payments/webhook/**",
                                "/api/v1/payments/return",
                                "/api/v1/payments/methods",
                                "/api/v1/pos/webhooks/**",
                                "/api/v1/pos/poster/callback",
                                "/api/v1/pos/poster/app/**",
                                "/api/v1/legal/**",
                                "/api/v1/support/help-center",
                                // Bulk-карточки заведений для ленты боксов — POST, поэтому здесь.
                                "/api/v1/partners/brief",
                                // «Подключить заведение» — заявка без аккаунта; лимит по IP на маршруте.
                                "/api/v1/partners/applications",
                                // Страницы по ссылке «Поделиться» открывают люди без приложения.
                                "/b/*", "/p/*", "/legal/*",
                                // Их скачивают iOS и Android без токена.
                                "/.well-known/apple-app-site-association", "/.well-known/assetlinks.json",
                                "/apple-app-site-association"
                        ).permitAll()
                        // Кабинет партнёра под токеном: маски ниже (/partners/*/…)
                        // совпадают и с /partners/me/…, поэтому идём раньше них.
                        .pathMatchers("/api/v1/partners/me/**").authenticated()
                        // Приглашение в команду заведения по ссылке из письма: страница и
                        // регистрация — без токена (лимит по IP на маршруте), /accept — под токеном.
                        .pathMatchers(HttpMethod.GET, "/api/v1/staff/invitations/*").permitAll()
                        .pathMatchers(HttpMethod.POST, "/api/v1/staff/invitations/*/register").permitAll()
                        .pathMatchers(HttpMethod.GET,
                                "/api/v1/boxes", "/api/v1/boxes/**",
                                "/api/v1/partners/*", "/api/v1/files/*",
                                // Карточка заведения открыта без входа — вместе с отзывами и рейтингом.
                                "/api/v1/partners/*/reviews", "/api/v1/partners/*/rating",
                                // Витрина главного экрана доступна гостю.
                                "/api/v1/stories", "/api/v1/ads/banners",
                                "/api/v1/partners/*/brief", "/api/v1/partners/*/share",
                                // Справочники для формы регистрации партнёра — она открывается
                                // до логина, поэтому города и категории должны быть публичными.
                                "/api/v1/catalog/categories", "/api/v1/catalog/categories/**",
                                "/api/v1/geo/cities", "/api/v1/geo/cities/**",
                                // Карта в форме регистрации: подсказки адреса и адрес по точке.
                                // Ходят в Nominatim, поэтому отдельный маршрут с лимитом по IP.
                                "/api/v1/geo/address/suggest", "/api/v1/geo/address/reverse"
                        ).permitAll()
                        .pathMatchers("/api/v1/admin/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .anyExchange().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(keycloakJwtAuthenticationConverter())))
                .build();
    }

    /**
     * Встроенные адреса плюс CORS_ALLOWED_ORIGINS из .env.prod (через запятую): так панели на
     * домене конкретного сервера (admin.&lt;домен&gt;, partner.&lt;домен&gt;) ходят в API без пересборки.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @org.springframework.beans.factory.annotation.Value("${CORS_ALLOWED_ORIGINS:}") String extraOrigins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(Stream.concat(Stream.of(
                "http://localhost:*",
                "https://dev.foodsave.kz",
                "https://app.dev.foodsave.kz",
                "https://admin.dev.foodsave.kz",
                "https://pro.dev.foodsave.kz",
                "https://app.foodsave.kz",
                "https://pro.foodsave.kz",
                "https://admin.foodsave.kz"
        ), Stream.of(extraOrigins.split(",")).map(String::trim).filter(o -> !o.isEmpty())).distinct().toList());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("X-Request-Id", "X-RateLimit-Remaining", "X-RateLimit-Reset"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private static Converter<Jwt, Mono<AbstractAuthenticationToken>> keycloakJwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter();
        return jwt -> {
            Set<GrantedAuthority> authorities = Stream
                    .concat(scopes.convert(jwt).stream(), realmRoles(jwt).stream())
                    .collect(Collectors.toSet());
            String principalName = jwt.getClaimAsString("foodsave_id");
            if (principalName == null || principalName.isBlank()) {
                principalName = jwt.getSubject();
            }
            return Mono.just(new JwtAuthenticationToken(jwt, authorities, principalName));
        };
    }

    @SuppressWarnings("unchecked")
    private static Collection<GrantedAuthority> realmRoles(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaim("realm_access");
        if (realmAccess == null) {
            return Set.of();
        }
        Object rolesObj = realmAccess.get("roles");
        if (!(rolesObj instanceof List<?> roles)) {
            return Set.of();
        }
        Set<GrantedAuthority> result = new HashSet<>();
        for (Object role : roles) {
            result.add(new SimpleGrantedAuthority("ROLE_" + role));
        }
        return result;
    }
}
