package kz.foodsave.gateway.permission;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Права из admin-platform (GET /api/v1/admin/me/permissions с тем же Authorization),
 * кэш в Redis на {@code cacheTtl} по jti токена (без jti — по sub).
 *
 * <p>Redis недоступен — идём в admin-platform напрямую, без кэша. admin-platform ответил
 * 4xx — прав нет (пустой набор, в кэш не кладём). 5xx, таймаут, нет связи —
 * {@link AdminPermissionSource.Unavailable}: решение принимает фильтр.</p>
 */
public class AdminPlatformPermissionSource implements AdminPermissionSource {

    private static final Logger log = LoggerFactory.getLogger(AdminPlatformPermissionSource.class);
    static final String CACHE_PREFIX = "admin-perms:";
    private static final String ME_PERMISSIONS = "/api/v1/admin/me/permissions";

    private final ReactiveStringRedisTemplate redis;
    private final WebClient client;
    private final AdminPermissionProperties props;

    public AdminPlatformPermissionSource(ReactiveStringRedisTemplate redis, AdminPermissionProperties props) {
        this.redis = redis;
        this.props = props;
        this.client = WebClient.builder().baseUrl(props.adminPlatformUrl().replaceAll("/$", "")).build();
    }

    @Override
    public Mono<Set<String>> permissions(Jwt jwt, String authorization) {
        String key = CACHE_PREFIX + cacheId(jwt);
        return redis.opsForValue().get(key)
                .timeout(props.timeout())
                .map(AdminPlatformPermissionSource::decode)
                .onErrorResume(e -> {
                    log.warn("Admin permission cache read failed ({}), asking admin-platform directly", e.toString());
                    return Mono.empty();
                })
                .switchIfEmpty(Mono.defer(() -> fetch(authorization)
                        .flatMap(fetched -> fetched.cacheable()
                                ? redis.opsForValue().set(key, encode(fetched.keys()), props.cacheTtl())
                                        .timeout(props.timeout())
                                        .onErrorResume(e -> Mono.just(false))
                                        .thenReturn(fetched.keys())
                                : Mono.just(fetched.keys()))));
    }

    private record Fetched(Set<String> keys, boolean cacheable) {}

    private Mono<Fetched> fetch(String authorization) {
        return client.get()
                .uri(ME_PERMISSIONS)
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .accept(MediaType.APPLICATION_JSON)
                .exchangeToMono(response -> {
                    if (response.statusCode().is2xxSuccessful()) {
                        return response.bodyToMono(String[].class)
                                .map(arr -> new Fetched(Set.copyOf(Arrays.asList(arr)), true))
                                .defaultIfEmpty(new Fetched(Set.of(), true));
                    }
                    if (response.statusCode().is4xxClientError()) {
                        log.info("admin-platform answered {} for {} — treating as no permissions",
                                response.statusCode().value(), ME_PERMISSIONS);
                        return response.releaseBody().thenReturn(new Fetched(Set.of(), false));
                    }
                    return response.releaseBody().then(Mono.<Fetched>error(new Unavailable(
                            "admin-platform answered " + response.statusCode().value(), null)));
                })
                .timeout(props.timeout())
                .onErrorMap(e -> !(e instanceof Unavailable), e -> new Unavailable(e.toString(), e));
    }

    static String cacheId(Jwt jwt) {
        String jti = jwt.getId();
        if (jti != null && !jti.isBlank()) return jti;
        return "sub:" + jwt.getSubject();
    }

    static String encode(Set<String> keys) {
        return String.join(",", keys);
    }

    static Set<String> decode(String value) {
        if (value == null || value.isBlank()) return Set.of();
        return Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
