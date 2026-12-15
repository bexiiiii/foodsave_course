package kz.foodsave.partnerservice.config;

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
        auth.requestMatchers(HttpMethod.GET, "/api/v1/partners/{id}").permitAll();
        // Карточка заведения в каталоге показывается и гостю — как и сам каталог боксов.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/partners/{id}/brief").permitAll();
        auth.requestMatchers(HttpMethod.POST, "/api/v1/partners/brief").permitAll();
        // «Поделиться» и страница по ссылке открываются у тех, у кого нет приложения.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/partners/{id}/share", "/share/**").permitAll();
        // Каталог кухонь — справочник для публичной формы регистрации.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/catalog/categories", "/api/v1/catalog/categories/**").permitAll();
        // «Подключить заведение» — публичная заявка без аккаунта (лимит по IP в контроллере).
        auth.requestMatchers(HttpMethod.POST, "/api/v1/partners/applications").permitAll();
        // Приглашение в команду по ссылке из письма: страницу и регистрацию открывает
        // человек без аккаунта (лимит по IP на шлюзе). Принятие (/accept) — под токеном.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/staff/invitations/*").permitAll();
        auth.requestMatchers(HttpMethod.POST, "/api/v1/staff/invitations/*/register").permitAll();
        auth.requestMatchers("/api/v1/admin/partners/**").hasAnyRole("ADMIN", "SUPER_ADMIN");
        auth.requestMatchers("/api/v1/admin/partner-applications", "/api/v1/admin/partner-applications/**")
                .hasAnyRole("ADMIN", "SUPER_ADMIN");

        // Отзывы (бывший review-service). Идут после правил партнёра, чтобы не менять их.
        // Кабинет заведения — строго под токеном: маска /partners/*/reviews ниже
        // совпадает и с /partners/me/reviews, а первое совпадение выигрывает.
        auth.requestMatchers("/api/v1/partners/me/**").authenticated();
        // Отзывы и рейтинг заведения показываются в карточке до входа.
        auth.requestMatchers(HttpMethod.GET,
                "/api/v1/partners/*/reviews",
                "/api/v1/partners/*/rating").permitAll();

        // Гео (бывший geo-service): города нужны форме регистрации партнёра до логина.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/geo/cities", "/api/v1/geo/cities/**").permitAll();
        // Карта в форме регистрации: подсказки адреса и адрес по точке (лимит по IP на шлюзе,
        // ответы Nominatim кэшируются в Redis). /geo/geocode и остальное — под токеном.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/geo/address/suggest", "/api/v1/geo/address/reverse").permitAll();
    }
}
