package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.adminplatform.api.dto.AdminPlatformDtos;
import kz.foodsave.adminplatform.application.PermissionCatalog;
import kz.foodsave.adminplatform.application.RoleService;
import kz.foodsave.adminplatform.domain.AdminRole;
import kz.foodsave.adminplatform.domain.AdminUser;
import kz.foodsave.adminplatform.grpc.AuthAccountsClient;
import kz.foodsave.shared.domain.softdelete.SoftDeletes;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Роли и права админки. Чтение — ADMIN и SUPER_ADMIN (шлюз дополнительно требует access.view),
 * любое изменение ролей и назначений — только SUPER_ADMIN; каждое изменение пишется в аудит.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Roles & Permissions")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class RolesController {

    private final RoleService roles;
    private final AuthAccountsClient accounts;

    public RolesController(RoleService roles, AuthAccountsClient accounts) {
        this.roles = roles;
        this.accounts = accounts;
    }

    @Operation(summary = "Список ролей с правами и числом участников")
    @GetMapping("/roles")
    public List<AdminPlatformDtos.RoleResponse> listRoles(
            @RequestParam(defaultValue = "false") boolean includeDeleted) {
        Map<UUID, Long> counts = roles.membersCount();
        return roles.listRoles(includeDeleted).stream()
                .map(r -> AdminPlatformDtos.roleResponse(r, roles.permissionsOf(r.getId()),
                        counts.getOrDefault(r.getId(), 0L)))
                .toList();
    }

    @Operation(summary = "Роль с правами и числом участников")
    @GetMapping("/roles/{id}")
    public AdminPlatformDtos.RoleResponse getRole(@PathVariable UUID id) {
        return response(roles.getRole(id));
    }

    @Operation(summary = "Каталог прав: ключ, группа, подпись, строка матрицы, описание, уровень")
    @GetMapping("/permissions")
    public List<PermissionCatalog.Permission> permissionCatalog() {
        return PermissionCatalog.ALL;
    }

    @Operation(summary = "Каталог прав по группам (Заказы, Возвраты, … Администраторы); level = view|edit|danger")
    @GetMapping("/permissions/catalog")
    public List<PermissionCatalog.Group> permissionGroups() {
        return PermissionCatalog.GROUPS;
    }

    @Operation(summary = "Создать роль (с нуля или копией другой роли)")
    @PostMapping("/roles")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlatformDtos.RoleResponse create(@Valid @RequestBody AdminPlatformDtos.CreateRoleRequest req) {
        AdminRole r = roles.createRole(req.name(), req.description(), req.permissions(), req.copyFromRoleId());
        return response(r);
    }

    @Operation(summary = "Переименовать роль и изменить описание (встроенную — только описание)")
    @PutMapping("/roles/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlatformDtos.RoleResponse update(
            @PathVariable UUID id, @Valid @RequestBody AdminPlatformDtos.UpdateRoleRequest req) {
        return response(roles.updateRole(id, req.name(), req.description()));
    }

    @Operation(summary = "Удалить роль (мягко, с причиной): встроенную нельзя, с участниками — 409 ROLE_HAS_MEMBERS")
    @DeleteMapping("/roles/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, @RequestParam(required = false) String reason) {
        roles.deleteRole(id, reason);
    }

    @Operation(summary = "Восстановить удалённую роль")
    @PostMapping("/roles/{id}/restore")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlatformDtos.RoleResponse restore(@PathVariable UUID id,
                                                  @RequestBody(required = false) AdminPlatformDtos.ReasonRequest req) {
        return response(roles.restoreRole(id, req == null ? null : req.reason()));
    }

    @Operation(summary = "Задать права роли (Super Admin ограничить нельзя; просмотр добавляется к изменению сам)")
    @PutMapping("/roles/{id}/permissions")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlatformDtos.RoleResponse setPermissions(
            @PathVariable UUID id, @Valid @RequestBody AdminPlatformDtos.SetPermissionsRequest req) {
        roles.setPermissions(id, req.permissions());
        return response(roles.getRole(id));
    }

    @Operation(summary = "Администраторы с этой ролью")
    @GetMapping("/roles/{id}/members")
    public List<AdminUserResponse> members(@PathVariable UUID id) {
        AdminRole role = roles.getRole(id);
        return roles.members(id).stream().map(u -> toResponse(u, role.getName())).toList();
    }

    @Operation(summary = "Убрать администратора из роли (останется без прав; себя нельзя)")
    @DeleteMapping("/roles/{id}/members/{userId}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable UUID id, @PathVariable UUID userId) {
        roles.removeMember(currentAdminId(), id, userId);
    }

    @Operation(summary = "Проверить наличие права у роли")
    @GetMapping("/roles/{id}/check")
    public boolean check(@PathVariable UUID id, @RequestParam String permission) {
        return roles.hasPermission(id, permission);
    }

    /** Администратор. name — «Имя Фамилия» (или email), deletion — отметка удаления или null. */
    public record AdminUserResponse(UUID id, String email, UUID roleId, String roleName,
                                    String status, java.time.Instant lastActive,
                                    String name, String firstName, String lastName, String phone,
                                    java.time.Instant createdAt, SoftDeletes.DeletionView deletion) {}

    @Operation(summary = "Список администраторов (удалённые — в конце, если includeDeleted)")
    @GetMapping("/admin-users")
    public List<AdminUserResponse> adminUsers(@RequestParam(defaultValue = "true") boolean includeDeleted) {
        var roleNames = new HashMap<UUID, String>();
        roles.listRoles(true).forEach(r -> roleNames.put(r.getId(), r.getName()));
        return roles.listAdminUsers(includeDeleted).stream()
                .map(u -> toResponse(u, u.getRoleId() == null ? null : roleNames.get(u.getRoleId())))
                .toList();
    }

    @Operation(summary = "Назначить/обновить роль администратору (существующему аккаунту)")
    @PostMapping("/admin-users")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public void assign(@Valid @RequestBody AdminPlatformDtos.AssignRoleRequest req) {
        roles.upsertAdminUser(req.userId(), req.email(), req.roleId(),
                req.firstName(), req.lastName(), req.phone());
    }

    /**
     * Новый администратор: Super Admin вводит имя, email, телефон, роль и пароль.
     * Аккаунт Keycloak (роль ADMIN) создаёт auth-service, затем — запись admin_users.
     * Пароль в ответ, в журнал и в лог не попадает.
     */
    @Operation(summary = "Создать администратора с паролем")
    @PostMapping("/admin-users/accounts")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminUserResponse createAccount(@Valid @RequestBody AdminPlatformDtos.CreateAdminRequest req) {
        AdminRole role = roles.getRole(req.roleId());
        if (role.isDeleted()) throw new FoodSaveException("ROLE_DELETED", "Роль удалена");
        if (role.isSuperAdmin()) throw new FoodSaveException("FORBIDDEN", "Super Admin назначается только в Keycloak");
        UUID id = accounts.createAdmin(req.firstName(), req.lastName(), req.email(), req.phone(), req.password());
        AdminUser u = roles.createAdminRecord(id, req.email(), req.roleId(), req.firstName(), req.lastName(), req.phone());
        return toResponse(u, role.getName());
    }

    @Operation(summary = "Изменить имя и телефон администратора")
    @PutMapping("/admin-users/{id}/profile")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminUserResponse updateProfile(@PathVariable UUID id,
                                           @Valid @RequestBody AdminPlatformDtos.AdminProfileRequest req) {
        AdminUser u = roles.updateAdminProfile(id, req.firstName(), req.lastName(), req.phone());
        return toResponse(u, roleNameOf(u));
    }

    @Operation(summary = "Удалить администратора (мягко, с причиной): роль и вход отключаются, запись остаётся")
    @DeleteMapping("/admin-users/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminUserResponse deleteAdmin(@PathVariable UUID id, @RequestParam String reason) {
        // Сначала выключаем вход: если Keycloak не ответил, удаления нет — иначе бывший админ
        // остался бы с рабочим входом и ролью ADMIN.
        try {
            accounts.setEnabled(id, false);
        } catch (RuntimeException e) {
            throw new kz.foodsave.shared.domain.exception.ConflictException("ADMIN_DISABLE_FAILED",
                    "Не удалось выключить вход администратора — удаление не выполнено, повторите");
        }
        AdminUser u;
        try {
            u = roles.deleteAdminUser(currentAdminId(), id, reason);
        } catch (RuntimeException e) {
            try { accounts.setEnabled(id, true); } catch (RuntimeException ignored) { /* остаётся выключенным — безопасно */ }
            throw e;
        }
        return toResponse(u, roleNameOf(u));
    }

    @Operation(summary = "Восстановить удалённого администратора с ролью")
    @PostMapping("/admin-users/{id}/restore")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminUserResponse restoreAdmin(@PathVariable UUID id,
                                          @Valid @RequestBody AdminPlatformDtos.RestoreAdminRequest req) {
        AdminUser existing = roles.adminUser(id)
                .orElseThrow(() -> new FoodSaveException("NOT_FOUND", "Администратор не найден"));
        accounts.setEnabled(id, true);
        AdminUser u = roles.upsertAdminUser(id, existing.getEmail(), req.roleId(), null, null, null);
        return toResponse(u, roleNameOf(u));
    }

    @Operation(summary = "Сменить роль администратора (нельзя себе)")
    @PutMapping("/admin-users/role")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public void changeRole(@Valid @RequestBody AdminPlatformDtos.ChangeRoleRequest req) {
        roles.changeUserRole(currentAdminId(), req.userId(), req.roleId());
    }

    private String roleNameOf(AdminUser u) {
        return u.getRoleId() == null ? null : roles.getRole(u.getRoleId()).getName();
    }

    private AdminPlatformDtos.RoleResponse response(AdminRole r) {
        return AdminPlatformDtos.roleResponse(r, roles.permissionsOf(r.getId()),
                roles.membersCount().getOrDefault(r.getId(), 0L));
    }

    static AdminUserResponse toResponse(AdminUser u, String roleName) {
        return new AdminUserResponse(u.getId(), u.getEmail(), u.getRoleId(), roleName,
                u.getStatus(), u.getLastActive(), u.displayName(), u.getFirstName(), u.getLastName(),
                u.getPhone(), u.getCreatedAt(), SoftDeletes.DeletionView.of(u.deletion()));
    }

    private static UUID currentAdminId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject"));
    }
}
