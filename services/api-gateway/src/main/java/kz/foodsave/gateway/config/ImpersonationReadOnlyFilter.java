package kz.foodsave.gateway.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;

/**
 * Режим «Войти как партнёр (только просмотр)»: токен, выданный админу от имени
 * владельца (auth-service, POST /api/v1/admin/impersonation), может только читать.
 *
 * <p>Любой запрос, кроме GET/HEAD/OPTIONS, с таким токеном получает
 * 403 {@code IMPERSONATION_READ_ONLY} и до сервисов не доходит.</p>
 *
 * <p>Как узнаём такой токен:
 * <ul>
 *   <li>клейм {@code read_only=true} — если в Keycloak когда-нибудь заведут mapper;</li>
 *   <li>иначе отметка в Redis {@code impersonation:jti:<jti>}, которую auth-service
 *       ставит до выдачи токена на всё время его жизни.</li>
 * </ul>
 * Обычные входы (пароль, код, Google/Apple, refresh) всегда идут со scope
 * {@code offline_access}, а токен просмотра — без него; auth-service не выдаст
 * токен просмотра с offline_access. Поэтому Redis проверяем только для токенов
 * без offline_access: у партнёров и покупателей лишнего запроса в Redis нет.
 * Если Redis при такой проверке недоступен — отказываем (503), а не пропускаем.</p>
 */
@Component
public class ImpersonationReadOnlyFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(ImpersonationReadOnlyFilter.class);
    /** Тот же префикс пишет auth-service (ImpersonationService.MARKER_PREFIX). */
    static final String MARKER_PREFIX = "impersonation:jti:";
    private static final Set<HttpMethod> SAFE = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS);
    private static final Duration REDIS_TIMEOUT = Duration.ofSeconds(2);

    private final ReactiveStringRedisTemplate redis;

    public ImpersonationReadOnlyFilter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public int getOrder() {
        // До остальных фильтров (rate limiter, circuit breaker): отказ не должен тратить их ресурсы.
        return Ordered.HIGHEST_PRECEDENCE + 100;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (SAFE.contains(exchange.getRequest().getMethod())) {
            return chain.filter(exchange);
        }
        // Сначала решение (без токена — ALLOW), и только потом один вызов chain.filter:
        // chain.filter завершается пустым Mono, switchIfEmpty после него вызвал бы цепочку дважды.
        return exchange.getPrincipal()
                .filter(JwtAuthenticationToken.class::isInstance)
                .map(p -> ((JwtAuthenticationToken) p).getToken())
                .flatMap(jwt -> verdict(jwt).map(v -> new Decision(v, jwt)))
                .defaultIfEmpty(new Decision(Verdict.ALLOW, null))
                .flatMap(d -> apply(d, exchange, chain));
    }

    private Mono<Void> apply(Decision d, ServerWebExchange exchange, GatewayFilterChain chain) {
        return switch (d.verdict()) {
            case ALLOW -> chain.filter(exchange);
            case READ_ONLY -> {
                log.info("IMPERSONATION_WRITE_BLOCKED sub={} jti={} {} {}", d.jwt().getSubject(),
                        d.jwt().getId(), exchange.getRequest().getMethod(), exchange.getRequest().getPath());
                yield reject(exchange, HttpStatus.FORBIDDEN, "IMPERSONATION_READ_ONLY",
                        "Режим просмотра от имени партнёра: изменения недоступны");
            }
            case UNKNOWN -> reject(exchange, HttpStatus.SERVICE_UNAVAILABLE,
                    "IMPERSONATION_CHECK_UNAVAILABLE", "Не удалось проверить права на изменение, повторите позже");
        };
    }

    private record Decision(Verdict verdict, Jwt jwt) {}

    private enum Verdict { ALLOW, READ_ONLY, UNKNOWN }

    private Mono<Verdict> verdict(Jwt jwt) {
        Object readOnly = jwt.getClaims().get("read_only");
        if (Boolean.TRUE.equals(readOnly) || "true".equals(readOnly)) return Mono.just(Verdict.READ_ONLY);
        if (hasOfflineScope(jwt)) return Mono.just(Verdict.ALLOW);
        String jti = jwt.getId();
        if (jti == null || jti.isBlank()) return Mono.just(Verdict.ALLOW);
        return redis.hasKey(MARKER_PREFIX + jti)
                .timeout(REDIS_TIMEOUT)
                .map(marked -> Boolean.TRUE.equals(marked) ? Verdict.READ_ONLY : Verdict.ALLOW)
                .defaultIfEmpty(Verdict.ALLOW)
                .onErrorResume(e -> {
                    log.warn("Impersonation marker check failed for jti={}: {}", jti, e.toString());
                    return Mono.just(Verdict.UNKNOWN);
                });
    }

    private static boolean hasOfflineScope(Jwt jwt) {
        String scope = jwt.getClaimAsString("scope");
        return scope != null && Arrays.asList(scope.split(" ")).contains("offline_access");
    }

    private static Mono<Void> reject(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"code\":\"" + code + "\",\"message\":\"" + message + "\",\"status\":" + status.value()
                + ",\"timestamp\":\"" + Instant.now() + "\",\"path\":\""
                + exchange.getRequest().getPath().value().replace("\\", "").replace("\"", "") + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }
}
