package kz.foodsave.shared.security;

import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Base security configuration each service can extend.
 *
 * Каждый микросервис — Resource Server (валидирует JWT через Keycloak JWKS).
 * Stateless, CSRF disabled (REST API), здоровье actuator открыто.
 */
public abstract class BaseSecurityConfig {

    protected final KeycloakJwtAuthConverter jwtAuthConverter;

    protected BaseSecurityConfig(KeycloakJwtAuthConverter jwtAuthConverter) {
        this.jwtAuthConverter = jwtAuthConverter;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(jwtAuthConverter)))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(
                            "/actuator/health",
                            "/actuator/health/**",
                            "/actuator/info",
                            "/actuator/prometheus",
                            "/v3/api-docs/**",
                            "/swagger-ui/**",
                            "/swagger-ui.html"
                    ).permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/public/**").permitAll();
                    configureAuthorization(auth);
                    auth.anyRequest().authenticated();
                });
        return http.build();
    }

    /**
     * Override in subclass to add service-specific request matchers
     * BEFORE the {@code anyRequest().authenticated()} catch-all.
     */
    protected abstract void configureAuthorization(
            org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth);
}
