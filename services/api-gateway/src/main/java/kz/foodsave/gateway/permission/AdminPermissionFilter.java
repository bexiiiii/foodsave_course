package kz.foodsave.gateway.permission;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Права кастомных ролей на /api/v1/admin/**.
 *
 * <p>GatewaySecurityConfig пускает сюда только Keycloak-роли ADMIN и SUPER_ADMIN; этот фильтр
 * дополнительно проверяет право из admin-platform (роль администратора в admin_users):
 * <ol>
 *   <li>SUPER_ADMIN в токене — пропускаем без проверки;</li>
 *   <li>/api/v1/admin/me/** — пропускаем всегда (UI так узнаёт свои права);</li>
 *   <li>метод + путь ищем в таблице {@code foodsave.admin-permissions.rules}; нет строки —
 *       пропускаем как раньше и один раз пишем WARN, чтобы дыры в таблице были видны;</li>
 *   <li>права берём через {@link AdminPermissionSource} (Redis-кэш 60 с по jti);
 *       нет права — 403 {@code {"code":"PERMISSION_DENIED","permission":"<ключ>"}}.</li>
 * </ol>
 * admin-platform недоступен: запись (POST/PUT/PATCH/DELETE) — 503, fail closed;
 * чтение (GET/HEAD) — пропускаем с WARN, fail open: админка не должна слепнуть из-за
 * одного сервиса, а данные всё равно охраняет роль ADMIN в самих сервисах.</p>
 *
 * <p>Порядок — сразу после {@code ImpersonationReadOnlyFilter}; аутентификация (WebFilter
 * Spring Security) к этому моменту уже прошла.</p>
 */
public class AdminPermissionFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(AdminPermissionFilter.class);

    static final String ADMIN_PREFIX = "/api/v1/admin";
    static final String ME_PREFIX = "/api/v1/admin/me";
    private static final Set<HttpMethod> READS = Set.of(HttpMethod.GET, HttpMethod.HEAD);
    private static final Pattern ID_SEGMENT = Pattern.compile(
            "^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|\\d+)$");
    private static final int MAX_WARNED_PATHS = 2000;

    private final AdminPermissionRules rules;
    private final AdminPermissionSource source;
    private final boolean enabled;
    private final Set<String> warnedPaths = ConcurrentHashMap.newKeySet();

    public AdminPermissionFilter(AdminPermissionRules rules, AdminPermissionSource source, boolean enabled) {
        this.rules = rules;
        this.source = source;
        this.enabled = enabled;
    }

    @Override
    public int getOrder() {
        // ImpersonationReadOnlyFilter — HIGHEST_PRECEDENCE + 100; мы сразу за ним.
        return Ordered.HIGHEST_PRECEDENCE + 110;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        HttpMethod method = exchange.getRequest().getMethod();
        if (!enabled || !isAdminPath(path) || HttpMethod.OPTIONS.equals(method)) {
            return chain.filter(exchange);
        }
        // /me/** — свои права и профиль; «/me/../orders» сюда не попадает (suspicious).
        if (isMePath(path) && !suspicious(path)) {
            return chain.filter(exchange);
        }
        // Сначала решение, потом один chain.filter (как в ImpersonationReadOnlyFilter).
        return exchange.getPrincipal()
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .flatMap(auth -> decide(auth, method, path, authorization(exchange, auth)))
                .defaultIfEmpty(Decision.allow())
                .flatMap(d -> apply(d, exchange, chain, method, path));
    }

    Mono<Decision> decide(JwtAuthenticationToken auth, HttpMethod method, String path, String authorization) {
        if (hasRole(auth, "SUPER_ADMIN")) return Mono.just(Decision.allow());
        if (suspicious(path)) return Mono.just(Decision.deny(""));
        Optional<String> required = rules.permissionFor(method, path);
        if (required.isEmpty()) {
            warnUnmapped(method, path);
            // Неизвестный путь: чтение пускаем (видно в логе), запись — только SUPER_ADMIN.
            return Mono.just(READS.contains(method) ? Decision.allow() : Decision.deny(""));
        }
        String permission = required.get();
        return source.permissions(auth.getToken(), authorization)
                .map(granted -> granted.contains("*") || granted.contains(permission)
                        ? Decision.allow() : Decision.deny(permission))
                .onErrorResume(e -> {
                    if (READS.contains(method)) {
                        log.warn("ADMIN_PERMISSION_FAIL_OPEN {} {} needs {}: permissions unavailable ({})",
                                method, path, permission, e.getMessage());
                        return Mono.just(Decision.allow());
                    }
                    log.warn("ADMIN_PERMISSION_FAIL_CLOSED {} {} needs {}: permissions unavailable ({})",
                            method, path, permission, e.getMessage());
                    return Mono.just(Decision.unavailable(permission));
                });
    }

    private Mono<Void> apply(Decision d, ServerWebExchange exchange, GatewayFilterChain chain,
                             HttpMethod method, String path) {
        return switch (d.verdict()) {
            case ALLOW -> chain.filter(exchange);
            case DENY -> {
                log.info("ADMIN_PERMISSION_DENIED {} {} needs {}", method, path, d.permission());
                yield reject(exchange, HttpStatus.FORBIDDEN, "PERMISSION_DENIED", d.permission(),
                        d.permission().isEmpty() ? "Недостаточно прав" : "Нет права «" + d.permission() + "»");
            }
            case UNAVAILABLE -> reject(exchange, HttpStatus.SERVICE_UNAVAILABLE, "PERMISSION_CHECK_UNAVAILABLE",
                    d.permission(), "Не удалось проверить права доступа, повторите позже");
        };
    }

    enum Verdict { ALLOW, DENY, UNAVAILABLE }

    record Decision(Verdict verdict, String permission) {
        static Decision allow() { return new Decision(Verdict.ALLOW, null); }
        static Decision deny(String permission) { return new Decision(Verdict.DENY, permission); }
        static Decision unavailable(String permission) { return new Decision(Verdict.UNAVAILABLE, permission); }
    }

    static boolean isAdminPath(String path) {
        return path.equals(ADMIN_PREFIX) || path.startsWith(ADMIN_PREFIX + "/");
    }

    static boolean isMePath(String path) {
        return path.equals(ME_PREFIX) || path.startsWith(ME_PREFIX + "/");
    }

    /** Обход таблицы через «..», «;» или закодированные слэши — сразу отказ. */
    static boolean suspicious(String path) {
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        // Любое %-кодирование: «/admin/%6frders» не совпадёт ни с одним правилом, а сервис за шлюзом
        // декодирует его в /admin/orders. Пути админки — только латиница, цифры, «-», «_», «.» и «/».
        return lower.contains("/../") || lower.endsWith("/..") || lower.contains("/./") || lower.endsWith("/.")
                || lower.contains("//") || lower.contains(";") || lower.contains("%") || lower.contains("\\");
    }

    private static boolean hasRole(JwtAuthenticationToken auth, String role) {
        String authority = "ROLE_" + role;
        for (GrantedAuthority a : auth.getAuthorities()) {
            if (authority.equals(a.getAuthority())) return true;
        }
        return false;
    }

    private static String authorization(ServerWebExchange exchange, JwtAuthenticationToken auth) {
        String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return header != null && !header.isBlank() ? header : "Bearer " + auth.getToken().getTokenValue();
    }

    private void warnUnmapped(HttpMethod method, String path) {
        String normalized = method + " " + normalize(path);
        if (warnedPaths.size() < MAX_WARNED_PATHS && warnedPaths.add(normalized)) {
            log.warn("ADMIN_PERMISSION_UNMAPPED {} — not in foodsave.admin-permissions.rules, allowed for ADMIN",
                    normalized);
        }
    }

    /** /orders/3f2c…/cancel → /orders/{id}/cancel: «один раз на путь», а не на каждый id. */
    static String normalize(String path) {
        StringBuilder sb = new StringBuilder();
        for (String s : AdminPermissionRules.segments(path)) {
            sb.append('/').append(ID_SEGMENT.matcher(s).matches() ? "{id}" : s);
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    private static Mono<Void> reject(ServerWebExchange exchange, HttpStatus status, String code,
                                     String permission, String message) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"code\":\"" + code + "\",\"permission\":\"" + json(permission)
                + "\",\"message\":\"" + json(message) + "\",\"status\":" + status.value()
                + ",\"timestamp\":\"" + Instant.now() + "\",\"path\":\""
                + json(exchange.getRequest().getPath().value()) + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    private static String json(String s) {
        if (s == null) return "";
        return s.replace("\\", "").replace("\"", "").replaceAll("[\\x00-\\x1F]", "");
    }
}
