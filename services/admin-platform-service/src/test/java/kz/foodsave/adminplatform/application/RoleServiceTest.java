package kz.foodsave.adminplatform.application;

import kz.foodsave.adminplatform.domain.AdminRole;
import kz.foodsave.adminplatform.domain.AdminUser;
import kz.foodsave.adminplatform.domain.Repositories.AdminRoleRepository;
import kz.foodsave.adminplatform.domain.Repositories.AdminUserRepository;
import kz.foodsave.adminplatform.domain.Repositories.RolePermissionRepository;
import kz.foodsave.adminplatform.domain.RolePermission;
import kz.foodsave.shared.domain.exception.ConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleServiceTest {

    private AdminRoleRepository roles;
    private RolePermissionRepository permissions;
    private AdminUserRepository users;
    private AuditService audit;
    private RoleService service;

    @BeforeEach
    void setUp() {
        roles = mock(AdminRoleRepository.class);
        permissions = mock(RolePermissionRepository.class);
        users = mock(AdminUserRepository.class);
        audit = mock(AuditService.class);
        service = new RoleService(roles, permissions, users, audit);
        when(roles.save(any(AdminRole.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void deleteSystemRoleIsConflict() {
        AdminRole admin = new AdminRole("ADMIN", false, true);
        when(roles.findById(admin.getId())).thenReturn(Optional.of(admin));
        ConflictException ex = assertThrows(ConflictException.class, () -> service.deleteRole(admin.getId()));
        assertEquals("ROLE_SYSTEM", ex.getCode());
        verify(roles, never()).delete(any());
    }

    @Test
    void deleteRoleWithMembersIsConflict() {
        AdminRole custom = new AdminRole("Поддержка ночью", false, false);
        when(roles.findById(custom.getId())).thenReturn(Optional.of(custom));
        when(users.countByRoleId(custom.getId())).thenReturn(2L);
        ConflictException ex = assertThrows(ConflictException.class, () -> service.deleteRole(custom.getId()));
        assertEquals("ROLE_HAS_MEMBERS", ex.getCode());
        verify(roles, never()).delete(any());
    }

    @Test
    void deleteEmptyCustomRoleIsAudited() {
        AdminRole custom = new AdminRole("Временная", false, false);
        when(roles.findById(custom.getId())).thenReturn(Optional.of(custom));
        when(users.countByRoleId(custom.getId())).thenReturn(0L);
        service.deleteRole(custom.getId(), "Не нужна");
        // Мягкое удаление: строка остаётся, отмечена удалённой.
        verify(roles, never()).delete(any());
        verify(roles).save(custom);
        org.junit.jupiter.api.Assertions.assertTrue(custom.isDeleted());
        assertEquals("Не нужна", custom.deletion().getDeleteReason());
        verify(audit).change(eq("ROLE_DELETE"), eq("ADMIN_ROLE"), eq(custom.getId().toString()),
                any(), any(), eq("Не нужна"));
    }

    @Test
    void createCopiesPermissionsAndAddsImpliedView() {
        AdminRole source = new AdminRole("SUPPORT_MANAGER", false, true);
        when(roles.findById(source.getId())).thenReturn(Optional.of(source));
        when(roles.findByName("Копия")).thenReturn(Optional.empty());
        when(permissions.findByRoleId(source.getId()))
                .thenReturn(List.of(new RolePermission(source.getId(), "order.cancel")));

        AdminRole created = service.createRole("Копия", " ", null, source.getId());

        assertNull(created.getDescription());
        ArgumentCaptor<RolePermission> saved = ArgumentCaptor.forClass(RolePermission.class);
        verify(permissions, times(2)).save(saved.capture());
        assertEquals(Set.of("order.cancel", "order.view"),
                Set.copyOf(saved.getAllValues().stream().map(RolePermission::getPermissionKey).toList()));
        verify(audit).record(eq("ROLE_CREATE"), eq("ADMIN_ROLE"), anyString(), any(), anyString(), anyString());
    }

    @Test
    void renamingSystemRoleIsConflict() {
        AdminRole admin = new AdminRole("ADMIN", false, true);
        when(roles.findById(admin.getId())).thenReturn(Optional.of(admin));
        assertThrows(ConflictException.class, () -> service.updateRole(admin.getId(), "Админ", null));
        // Описание встроенной роли менять можно.
        service.updateRole(admin.getId(), "ADMIN", "Все разделы");
        assertEquals("Все разделы", admin.getDescription());
    }

    @Test
    void keycloakAdminWithoutRecordGetsBuiltInAdminPermissions() {
        UUID userId = UUID.randomUUID();
        AdminRole admin = new AdminRole("ADMIN", false, true);
        when(users.findById(userId)).thenReturn(Optional.empty());
        when(roles.findByName("ADMIN")).thenReturn(Optional.of(admin));
        when(permissions.findByRoleId(admin.getId()))
                .thenReturn(List.of(new RolePermission(admin.getId(), "order.view")));

        assertEquals(Set.of("order.view"), service.effectivePermissionsForUser(userId, true));
        assertEquals(Set.of(), service.effectivePermissionsForUser(userId, false));
    }

    @Test
    void memberRemovedFromRoleHasNoPermissions() {
        UUID userId = UUID.randomUUID();
        AdminUser user = new AdminUser(userId, "a@foodsave.kz", null);
        when(users.findById(userId)).thenReturn(Optional.of(user));
        assertEquals(Set.of(), service.effectivePermissionsForUser(userId, true));
    }
}
