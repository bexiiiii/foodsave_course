package kz.foodsave.supportservice.config;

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
        // Method-level @PreAuthorize охраняет endpoints; admin-маршруты также фильтруются на gateway.
    }
}
