package kz.foodsave.gateway.permission;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminPermissionRulesTest {

    /** Настоящая таблица из application.yml шлюза. */
    private static AdminPermissionRules table;

    @BeforeAll
    static void loadTable() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("gateway", new ClassPathResource("application.yml"));
        Binder binder = new Binder(ConfigurationPropertySources.from(sources));
        List<AdminPermissionProperties.Rule> rules = binder
                .bind("foodsave.admin-permissions.rules", Bindable.listOf(AdminPermissionProperties.Rule.class))
                .get();
        table = new AdminPermissionRules(rules);
    }

    private static String need(HttpMethod method, String path) {
        return table.permissionFor(method, path).orElse(null);
    }

    @Test
    void segmentMatching() {
        String[] p = AdminPermissionRules.segments("/api/v1/admin/orders/*/cancel");
        assertTrue(AdminPermissionRules.matches(p, 0, AdminPermissionRules.segments("/api/v1/admin/orders/42/cancel"), 0));
        assertFalse(AdminPermissionRules.matches(p, 0, AdminPermissionRules.segments("/api/v1/admin/orders/cancel"), 0));
        assertFalse(AdminPermissionRules.matches(p, 0, AdminPermissionRules.segments("/api/v1/admin/orders/1/2/cancel"), 0));

        String[] all = AdminPermissionRules.segments("/api/v1/admin/roles/**");
        assertTrue(AdminPermissionRules.matches(all, 0, AdminPermissionRules.segments("/api/v1/admin/roles"), 0));
        assertTrue(AdminPermissionRules.matches(all, 0, AdminPermissionRules.segments("/api/v1/admin/roles/1/members"), 0));
        assertFalse(AdminPermissionRules.matches(all, 0, AdminPermissionRules.segments("/api/v1/admin/roles-x"), 0));

        String[] mid = AdminPermissionRules.segments("/api/v1/admin/**/audit");
        assertTrue(AdminPermissionRules.matches(mid, 0, AdminPermissionRules.segments("/api/v1/admin/orders/1/audit"), 0));
        assertFalse(AdminPermissionRules.matches(mid, 0, AdminPermissionRules.segments("/api/v1/admin/orders/1"), 0));

        String[] named = AdminPermissionRules.segments("/api/v1/admin/users/{id}/block");
        assertTrue(AdminPermissionRules.matches(named, 0, AdminPermissionRules.segments("/api/v1/admin/users/abc/block/"), 0));
    }

    @Test
    void firstMatchWinsAndMethodsFilter() {
        AdminPermissionRules rules = new AdminPermissionRules(List.of(
                new AdminPermissionProperties.Rule("POST", "/api/v1/admin/orders/*/cancel", "order.cancel"),
                new AdminPermissionProperties.Rule("GET", "/api/v1/admin/orders/**", "order.view"),
                new AdminPermissionProperties.Rule("PUT, PATCH", "/api/v1/admin/orders/**", "order.edit"),
                new AdminPermissionProperties.Rule("*", "/api/v1/admin/orders/**", "order.any")));
        assertEquals(Optional.of("order.cancel"), rules.permissionFor(HttpMethod.POST, "/api/v1/admin/orders/1/cancel"));
        assertEquals(Optional.of("order.view"), rules.permissionFor(HttpMethod.GET, "/api/v1/admin/orders/1/cancel"));
        assertEquals(Optional.of("order.view"), rules.permissionFor(HttpMethod.HEAD, "/api/v1/admin/orders"));
        assertEquals(Optional.of("order.edit"), rules.permissionFor(HttpMethod.PATCH, "/api/v1/admin/orders/1"));
        assertEquals(Optional.of("order.any"), rules.permissionFor(HttpMethod.DELETE, "/api/v1/admin/orders/1"));
        assertEquals(Optional.empty(), rules.permissionFor(HttpMethod.GET, "/api/v1/admin/unknown"));
    }

    @Test
    void realTableReadsAreView() {
        assertEquals("order.view", need(HttpMethod.GET, "/api/v1/admin/orders"));
        assertEquals("order.view", need(HttpMethod.GET, "/api/v1/admin/orders/5b0e/audit"));
        assertEquals("refund.view", need(HttpMethod.GET, "/api/v1/admin/refund-requests"));
        assertEquals("partner.view", need(HttpMethod.GET, "/api/v1/admin/partners/1/menu/items"));
        assertEquals("finance.view", need(HttpMethod.GET, "/api/v1/admin/partners/1/statement"));
        assertEquals("finance.view", need(HttpMethod.GET, "/api/v1/admin/bi/cash-flow"));
        assertEquals("analytics.view", need(HttpMethod.GET, "/api/v1/admin/analytics/cohort"));
        assertEquals("analytics.view", need(HttpMethod.GET, "/api/v1/admin/notifications/installs"));
        assertEquals("dashboard.view", need(HttpMethod.GET, "/api/v1/admin/dashboard"));
        assertEquals("access.view", need(HttpMethod.GET, "/api/v1/admin/roles"));
        assertEquals("access.view", need(HttpMethod.GET, "/api/v1/admin/permissions"));
        assertEquals("user.view", need(HttpMethod.GET, "/api/v1/admin/users/1/crm"));
    }

    @Test
    void realTableDangerousActions() {
        assertEquals("order.cancel", need(HttpMethod.POST, "/api/v1/admin/orders/1/cancel"));
        assertEquals("order.edit", need(HttpMethod.POST, "/api/v1/admin/orders/1/complete"));
        assertEquals("support.refund", need(HttpMethod.POST, "/api/v1/admin/refund-requests/1/decision"));
        assertEquals("support.refund", need(HttpMethod.POST, "/api/v1/admin/tickets/1/refund"));
        assertEquals("refund.edit", need(HttpMethod.POST, "/api/v1/admin/refund-requests/1/review"));
        assertEquals("payout.approve", need(HttpMethod.POST, "/api/v1/admin/payouts/1/approve"));
        assertEquals("payout.approve", need(HttpMethod.POST, "/api/v1/admin/payouts/bulk-approve"));
        assertEquals("commission.edit", need(HttpMethod.PUT, "/api/v1/admin/commissions/global"));
        assertEquals("access.manage", need(HttpMethod.POST, "/api/v1/admin/roles"));
        assertEquals("access.manage", need(HttpMethod.DELETE, "/api/v1/admin/roles/1"));
        assertEquals("access.manage", need(HttpMethod.PUT, "/api/v1/admin/admin-users/role"));
        assertEquals("user.manage", need(HttpMethod.POST, "/api/v1/admin/users/1/block"));
        assertEquals("user.edit", need(HttpMethod.POST, "/api/v1/admin/users/1/crm/notes"));
        assertEquals("session.terminate", need(HttpMethod.DELETE, "/api/v1/admin/sessions/1"));
        assertEquals("finance.adjust", need(HttpMethod.POST, "/api/v1/admin/transactions/manual-correction"));
        assertEquals("partner.suspend", need(HttpMethod.PUT, "/api/v1/admin/partners/1/suspend"));
        assertEquals("partner.moderate", need(HttpMethod.POST, "/api/v1/admin/partner-applications/1/approve"));
        assertEquals("partner.edit", need(HttpMethod.PUT, "/api/v1/admin/partners/1/hours"));
        assertEquals("box.delete", need(HttpMethod.DELETE, "/api/v1/admin/boxes/1"));
        assertEquals("box.edit", need(HttpMethod.PUT, "/api/v1/admin/boxes/settings/x"));
        assertEquals("marketing.broadcast", need(HttpMethod.POST, "/api/v1/admin/notifications/broadcasts"));
        assertEquals("marketing.campaigns", need(HttpMethod.POST, "/api/v1/admin/notifications/broadcasts/1/cancel"));
        assertEquals("user.edit", need(HttpMethod.POST, "/api/v1/admin/notifications/user"));
        assertEquals("notification.edit", need(HttpMethod.PUT, "/api/v1/admin/notifications/templates/a/ru"));
        assertEquals("bonus.adjust", need(HttpMethod.POST, "/api/v1/admin/bonus/adjust"));
        assertEquals("fraud.configure", need(HttpMethod.PUT, "/api/v1/admin/fraud/thresholds"));
        assertEquals("fraud.manage", need(HttpMethod.PUT, "/api/v1/admin/fraud/signals/1/resolve"));
        assertEquals("geo.pause", need(HttpMethod.POST, "/api/v1/admin/geo/cities/1/pause"));
        assertEquals("review.delete", need(HttpMethod.DELETE, "/api/v1/admin/reviews/1"));
        assertEquals("partner.impersonate", need(HttpMethod.POST, "/api/v1/admin/impersonation"));
    }

    @Test
    void unmappedPathHasNoRule() {
        assertEquals(null, need(HttpMethod.GET, "/api/v1/admin/something-new"));
    }
}
