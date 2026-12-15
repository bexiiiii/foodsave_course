package kz.foodsave.gateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import reactor.core.publisher.Mono;

@Configuration
public class RateLimiterConfig {

    /** Rate-limit by JWT subject when authenticated, otherwise by remote IP. */
    @Bean
    @Primary
    public KeyResolver userKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .ofType(Authentication.class)
                .flatMap(authentication -> Mono.justOrEmpty(authentication.getName()))
                .switchIfEmpty(Mono.fromSupplier(() -> remoteAddress(exchange)));
    }

    /** Strict rate-limit by phone for OTP — caller passes ?phone=... query param. */
    @Bean
    public KeyResolver phoneKeyResolver() {
        return exchange -> {
            String phone = exchange.getRequest().getQueryParams().getFirst("phone");
            if (phone == null) phone = remoteAddress(exchange);
            return Mono.just(phone);
        };
    }

    /** Rate-limit by remote IP (для anonymous endpoints типа OTP send). */
    @Bean
    public KeyResolver ipKeyResolver() {
        return exchange -> {
            // Если за proxy/CF, берём из X-Forwarded-For. Иначе remote addr.
            String xff = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                int comma = xff.indexOf(',');
                return Mono.just(comma > 0 ? xff.substring(0, comma).trim() : xff.trim());
            }
            return Mono.just(remoteAddress(exchange));
        };
    }

    private static String remoteAddress(ServerWebExchange exchange) {
        if (exchange.getRequest().getRemoteAddress() == null) return "unknown";
        return exchange.getRequest().getRemoteAddress().getAddress().getHostAddress();
    }
}
