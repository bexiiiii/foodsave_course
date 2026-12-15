package kz.foodsave.authservice.config;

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
        auth.requestMatchers(HttpMethod.POST,
                "/api/v1/auth/otp/send",
                "/api/v1/auth/otp/verify",
                "/api/v1/auth/login",
                "/api/v1/auth/token/refresh",
                "/api/v1/auth/social/google",
                "/api/v1/auth/social/apple",
                // Регистрация и сброс пароля вызываются до логина.
                "/api/v1/auth/register",
                "/api/v1/auth/register/resend",
                "/api/v1/auth/register/verify",
                "/api/v1/auth/password/reset/request",
                "/api/v1/auth/password/reset/confirm"
        ).permitAll();
    }
}
