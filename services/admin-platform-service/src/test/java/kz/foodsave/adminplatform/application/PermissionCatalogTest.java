package kz.foodsave.adminplatform.application;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionCatalogTest {

    @Test
    void keysAreUnique() {
        Set<String> seen = new HashSet<>();
        PermissionCatalog.ALL.forEach(p -> assertTrue(seen.add(p.key()), "duplicate " + p.key()));
    }

    @Test
    void legacyKeysAreKept() {
        // Их проверяют сервисы (@RequiresPermission) и уже выданные роли — переименовывать нельзя.
        List.of("user.view", "user.manage", "session.terminate", "partner.view", "partner.moderate",
                "partner.edit", "order.view", "support.refund", "support.tickets", "finance.view",
                "finance.reconcile", "finance.adjust", "payout.approve", "commission.edit",
                "marketing.campaigns", "content.edit", "loyalty.manage", "analytics.view",
                "fraud.manage", "automation.manage", "audit.view", "access.manage")
                .forEach(k -> assertTrue(PermissionCatalog.KEYS.contains(k), k));
    }

    @Test
    void everyPermissionHasKnownGroupAndLevel() {
        Set<String> levels = Set.of(PermissionCatalog.VIEW, PermissionCatalog.EDIT, PermissionCatalog.DANGER);
        for (PermissionCatalog.Permission p : PermissionCatalog.ALL) {
            assertTrue(PermissionCatalog.GROUP_ORDER.contains(p.group()), p.key() + " group " + p.group());
            assertTrue(levels.contains(p.level()), p.key());
            assertTrue(p.area() != null && !p.area().isBlank(), p.key());
            assertTrue(p.description() != null && !p.description().isBlank(), p.key());
        }
    }

    @Test
    void groupsFollowOrderAndCoverAll() {
        assertEquals(PermissionCatalog.GROUP_ORDER,
                PermissionCatalog.GROUPS.stream().map(PermissionCatalog.Group::name).toList());
        assertEquals(PermissionCatalog.ALL.size(),
                PermissionCatalog.GROUPS.stream().mapToInt(g -> g.permissions().size()).sum());
    }

    @Test
    void editImpliesViewOfTheSameRow() {
        assertEquals(Set.of("order.cancel", "order.view"),
                PermissionCatalog.withImplied(Set.of("order.cancel")));
        assertEquals(Set.of("support.refund", "refund.view"),
                PermissionCatalog.withImplied(Set.of("support.refund")));
        // У строки «Сессии» нет права просмотра — ничего не добавляется.
        assertEquals(Set.of("session.terminate"), PermissionCatalog.withImplied(Set.of("session.terminate")));
    }
}
