package kz.foodsave.gateway.permission;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminPermissionFilterTest {

    private static final AdminPermissionRules RULES = new AdminPermissionRules(List.of(
            new AdminPermissionProperties.Rule("POST", "/api/v1/admin/orders/*/cancel", "order.cancel"),
            new AdminPermissionProperties.Rule("GET", "/api/v1/admin/orders/**", "order.view"),
            new AdminPermissionProperties.Rule("*", "/api/v1/admin/orders/**", "order.edit")));

    private final AtomicInteger sourceCalls = new AtomicInteger();

    private AdminPermissionSource granted(String... keys) {
        return (jwt, auth) -> {
            sourceCalls.incrementAndGet();
            return Mono.just(Set.of(keys));
        };
    }

    private AdminPermissionSource unavailable() {
        return (jwt, auth) -> {
            sourceCalls.incrementAndGet();
            return Mono.error(new AdminPermissionSource.Unavailable("down", null));
        };
    }

    private static ServerWebExchange exchange(HttpMethod method, String path, String... roles) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject("u-1").claim("jti", "jti-1").build();
        JwtAuthenticationToken auth = new JwtAuthenticationToken(jwt,
                java.util.Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
        MockServerWebExchange base = MockServerWebExchange.from(
                MockServerHttpRequest.method(method, java.net.URI.create(path)).header("Authorization", "Bearer token"));
        return base.mutate().principal(Mono.<java.security.Principal>just(auth)).build();
    }

    private static boolean run(AdminPermissionFilter filter, ServerWebExchange exchange) {
        AtomicBoolean passed = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            passed.set(true);
            return Mono.empty();
        };
        filter.filter(exchange, chain).block();
        return passed.get();
    }

    @Test
    void superAdminPassesWithoutLookup() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted(), true);
        assertTrue(run(f, exchange(HttpMethod.POST, "/api/v1/admin/orders/1/cancel", "ADMIN", "SUPER_ADMIN")));
        assertEquals(0, sourceCalls.get());
    }

    @Test
    void mePathAlwaysAllowed() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted(), true);
        assertTrue(run(f, exchange(HttpMethod.GET, "/api/v1/admin/me/permissions", "ADMIN")));
        assertEquals(0, sourceCalls.get());
    }

    @Test
    void nonAdminPathIgnored() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted(), true);
        assertTrue(run(f, exchange(HttpMethod.POST, "/api/v1/orders/1/cancel", "CUSTOMER")));
        assertTrue(run(f, exchange(HttpMethod.GET, "/api/v1/administrators", "CUSTOMER")));
        assertEquals(0, sourceCalls.get());
    }

    @Test
    void grantedPermissionPasses() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted("order.view", "order.cancel"), true);
        assertTrue(run(f, exchange(HttpMethod.POST, "/api/v1/admin/orders/1/cancel", "ADMIN")));
    }

    @Test
    void wildcardFromAdminPlatformPasses() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted("*"), true);
        assertTrue(run(f, exchange(HttpMethod.DELETE, "/api/v1/admin/orders/1", "ADMIN")));
    }

    @Test
    void missingPermissionIs403WithKey() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted("order.view"), true);
        ServerWebExchange ex = exchange(HttpMethod.POST, "/api/v1/admin/orders/1/cancel", "ADMIN");
        assertFalse(run(f, ex));
        assertEquals(HttpStatus.FORBIDDEN, ex.getResponse().getStatusCode());
        String body = ((org.springframework.mock.http.server.reactive.MockServerHttpResponse) ex.getResponse())
                .getBodyAsString().block();
        assertTrue(body.contains("\"code\":\"PERMISSION_DENIED\""), body);
        assertTrue(body.contains("\"permission\":\"order.cancel\""), body);
    }

    @Test
    void unmappedPathAllowsReadsButNotWrites() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted(), true);
        assertTrue(run(f, exchange(HttpMethod.GET, "/api/v1/admin/new-thing", "ADMIN")));
        assertFalse(run(f, exchange(HttpMethod.POST, "/api/v1/admin/new-thing", "ADMIN")));
        assertTrue(run(f, exchange(HttpMethod.POST, "/api/v1/admin/new-thing", "SUPER_ADMIN")));
        assertEquals(0, sourceCalls.get());
    }

    @Test
    void unavailableFailsOpenForReads() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, unavailable(), true);
        assertTrue(run(f, exchange(HttpMethod.GET, "/api/v1/admin/orders", "ADMIN")));
    }

    @Test
    void unavailableFailsClosedForWrites() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, unavailable(), true);
        ServerWebExchange ex = exchange(HttpMethod.POST, "/api/v1/admin/orders/1/cancel", "ADMIN");
        assertFalse(run(f, ex));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getResponse().getStatusCode());
    }

    @Test
    void traversalIsDenied() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted("order.view"), true);
        ServerWebExchange ex = exchange(HttpMethod.GET, "/api/v1/admin/orders/%2e%2e/users", "ADMIN");
        assertFalse(run(f, ex));
        assertEquals(HttpStatus.FORBIDDEN, ex.getResponse().getStatusCode());
    }

    @Test
    void meTraversalIsNotTreatedAsMe() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted("order.view"), true);
        ServerWebExchange ex = exchange(HttpMethod.POST, "/api/v1/admin/me/../orders/1/cancel", "ADMIN");
        assertFalse(run(f, ex));
        assertEquals(HttpStatus.FORBIDDEN, ex.getResponse().getStatusCode());
    }

    @Test
    void disabledPassesEverything() {
        AdminPermissionFilter f = new AdminPermissionFilter(RULES, granted(), false);
        assertTrue(run(f, exchange(HttpMethod.POST, "/api/v1/admin/orders/1/cancel", "ADMIN")));
    }

    @Test
    void decisionHelpers() {
        assertEquals("/api/v1/admin/orders/{id}/cancel",
                AdminPermissionFilter.normalize("/api/v1/admin/orders/3f2c1a4e-1111-2222-3333-444455556666/cancel"));
        assertEquals("/api/v1/admin/users/{id}", AdminPermissionFilter.normalize("/api/v1/admin/users/42/"));
        assertTrue(AdminPermissionFilter.suspicious("/api/v1/admin/me/../orders"));
        assertFalse(AdminPermissionFilter.suspicious("/api/v1/admin/orders/1"));
        assertTrue(AdminPermissionFilter.suspicious("/api/v1/admin/%6frders/1/cancel"));
        assertTrue(AdminPermissionFilter.suspicious("/api/v1/admin//orders/1"));
        assertTrue(AdminPermissionFilter.isMePath("/api/v1/admin/me"));
        assertFalse(AdminPermissionFilter.isMePath("/api/v1/admin/members"));
        assertNull(AdminPermissionFilter.Decision.allow().permission());
    }
}
