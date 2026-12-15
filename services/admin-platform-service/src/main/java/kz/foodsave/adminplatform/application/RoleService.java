package kz.foodsave.adminplatform.application;

import kz.foodsave.adminplatform.domain.AdminRole;
import kz.foodsave.adminplatform.domain.AdminUser;
import kz.foodsave.adminplatform.domain.Repositories.AdminRoleRepository;
import kz.foodsave.adminplatform.domain.Repositories.AdminUserRepository;
import kz.foodsave.adminplatform.domain.Repositories.RolePermissionRepository;
import kz.foodsave.adminplatform.domain.RolePermission;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.domain.softdelete.SoftDeletes;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional
public class RoleService {

    /** Встроенная роль, права которой получает Keycloak-ADMIN без записи в admin_users. */
    public static final String DEFAULT_ADMIN_ROLE = "ADMIN";

    private final AdminRoleRepository roles;
    private final RolePermissionRepository permissions;
    private final AdminUserRepository users;
    private final AuditService audit;

    public RoleService(AdminRoleRepository roles, RolePermissionRepository permissions,
                       AdminUserRepository users, AuditService audit) {
        this.roles = roles;
        this.permissions = permissions;
        this.users = users;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<AdminRole> listRoles() {
        return listRoles(false);
    }

    /** Роли; удалённые — только по запросу «Показать удалённые», в конце списка. */
    @Transactional(readOnly = true)
    public List<AdminRole> listRoles(boolean includeDeleted) {
        return roles.findAll().stream()
                .filter(r -> includeDeleted || !r.isDeleted())
                // Сначала встроенные (Super Admin первым), потом свои — по имени.
                .sorted(Comparator.comparing((AdminRole r) -> !r.isSuperAdmin())
                        .thenComparing(r -> !r.isBuiltIn())
                        .thenComparing(AdminRole::getName, String.CASE_INSENSITIVE_ORDER))
                .sorted(Comparator.comparing(AdminRole::isDeleted))
                .toList();
    }

    @Transactional(readOnly = true)
    public AdminRole getRole(UUID roleId) {
        return roles.findById(roleId)
                .orElseThrow(() -> new NotFoundException("AdminRole", roleId.toString()));
    }

    /** Сколько администраторов в каждой роли (роли без участников в карте отсутствуют). */
    @Transactional(readOnly = true)
    public Map<UUID, Long> membersCount() {
        Map<UUID, Long> result = new HashMap<>();
        for (Object[] row : users.countByRole()) {
            result.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<AdminUser> members(UUID roleId) {
        getRole(roleId);
        return users.findByRoleId(roleId);
    }

    @Transactional(readOnly = true)
    public Set<String> permissionsOf(UUID roleId) {
        return permissions.findByRoleId(roleId).stream()
                .map(RolePermission::getPermissionKey).collect(Collectors.toCollection(TreeSet::new));
    }

    @Transactional(readOnly = true)
    public boolean hasPermission(UUID roleId, String permissionKey) {
        AdminRole role = getRole(roleId);
        if (role.isDeleted()) return false;
        if (role.isSuperAdmin()) return true;   // super admin — всё включено, ограничить нельзя
        return permissions.findByRoleId(roleId).stream()
                .anyMatch(p -> p.getPermissionKey().equals(permissionKey));
    }

    @Transactional(readOnly = true)
    public boolean hasPermissionForUser(UUID userId, String permissionKey) {
        AdminUser u = users.findById(userId).orElse(null);
        if (u == null || u.isDeleted() || u.getRoleId() == null) return false;
        return hasPermission(u.getRoleId(), permissionKey);
    }

    @Transactional(readOnly = true)
    public Set<String> effectivePermissionsForUser(UUID userId) {
        return effectivePermissionsForUser(userId, false);
    }

    /**
     * Права администратора для шлюза и UI.
     *
     * <p>Нет записи в admin_users, но в Keycloak есть роль ADMIN — это администратор,
     * заведённый до ролей: он получает права встроенной роли ADMIN (как и раньше, шлюз
     * пускал его везде). Запись есть, а роли нет (участника убрали из роли) — прав нет.</p>
     */
    @Transactional(readOnly = true)
    public Set<String> effectivePermissionsForUser(UUID userId, boolean keycloakAdmin) {
        AdminUser u = users.findById(userId).orElse(null);
        AdminRole role;
        if (u == null) {
            if (!keycloakAdmin) return Set.of();
            role = roles.findByName(DEFAULT_ADMIN_ROLE).orElse(null);
        } else {
            // Удалённый администратор и администратор без роли прав не имеют.
            if (u.isDeleted() || u.getRoleId() == null) return Set.of();
            role = roles.findById(u.getRoleId()).orElse(null);
        }
        if (role == null || role.isDeleted()) return Set.of();
        if (role.isSuperAdmin()) return Set.of("*");
        return permissionsOf(role.getId());
    }

    /** Старый вызов: роль без описания и прав. */
    public AdminRole createRole(String name) {
        return createRole(name, null, null, null);
    }

    /**
     * Новая роль. Права: из copyFromRoleId (если задан), permissions их заменяют, если переданы.
     * Скопировать Super Admin нельзя — у него нет строк прав, только флаг.
     */
    public AdminRole createRole(String name, String description, Set<String> permissionKeys, UUID copyFromRoleId) {
        String trimmed = requireName(name);
        roles.findByName(trimmed).ifPresent(r -> {
            throw new ConflictException("ROLE_NAME_TAKEN", "Role already exists: " + trimmed);
        });
        Set<String> keys = Set.of();
        String copiedFrom = null;
        if (copyFromRoleId != null) {
            AdminRole source = getRole(copyFromRoleId);
            keys = source.isSuperAdmin() ? PermissionCatalog.KEYS : permissionsOf(source.getId());
            copiedFrom = source.getName();
        }
        if (permissionKeys != null) keys = permissionKeys;
        validateKeys(keys);
        Set<String> effective = new TreeSet<>(PermissionCatalog.withImplied(keys));

        AdminRole role = new AdminRole(trimmed, false, false);
        role.setDescription(blankToNull(description));
        AdminRole saved = roles.save(role);
        for (String key : effective) {
            permissions.save(new RolePermission(saved.getId(), key));
        }
        audit.record("ROLE_CREATE", "ADMIN_ROLE", saved.getId().toString(), null,
                AuditService.json(roleFields(saved, effective)),
                copiedFrom == null ? "Новая роль" : "Копия роли " + copiedFrom);
        return saved;
    }

    /** Имя и описание. Встроенные роли не переименовываются: их имена совпадают с ролями Keycloak. */
    public AdminRole updateRole(UUID roleId, String name, String description) {
        AdminRole role = alive(roleId);
        String trimmed = requireName(name);
        Map<String, Object> before = roleFields(role, null);
        if (!trimmed.equals(role.getName())) {
            if (role.isBuiltIn()) {
                throw new ConflictException("ROLE_SYSTEM", "System role cannot be renamed");
            }
            roles.findByName(trimmed).filter(r -> !r.getId().equals(roleId)).ifPresent(r -> {
                throw new ConflictException("ROLE_NAME_TAKEN", "Role already exists: " + trimmed);
            });
            role.rename(trimmed);
        }
        role.setDescription(blankToNull(description));
        AdminRole saved = roles.save(role);
        audit.change("ROLE_UPDATE", "ADMIN_ROLE", roleId.toString(), before, roleFields(saved, null), null);
        return saved;
    }

    /** Старый вызов без причины. */
    public void deleteRole(UUID roleId) {
        deleteRole(roleId, null);
    }

    /**
     * Удалить роль — мягко: строка и её права остаются (видны зачёркнутыми, с тем, кто,
     * когда и почему удалил), но роль больше не даёт прав и не назначается.
     * Встроенную нельзя, с участниками — 409 (сначала переназначьте их).
     */
    public void deleteRole(UUID roleId, String reason) {
        AdminRole role = getRole(roleId);
        if (role.isDeleted()) return;
        if (role.isBuiltIn() || role.isSuperAdmin()) {
            throw new ConflictException("ROLE_SYSTEM", "System role cannot be deleted");
        }
        long members = users.countByRoleId(roleId);
        if (members > 0) {
            throw new ConflictException("ROLE_HAS_MEMBERS",
                    "Role has " + members + " member(s); reassign them first");
        }
        Map<String, Object> before = roleFields(role, permissionsOf(roleId));
        role.markDeleted(currentActorId(), currentActorName(), reason);
        roles.save(role);
        Map<String, Object> after = new LinkedHashMap<>(before);
        after.put("deletedAt", role.deletion().getDeletedAt().toString());
        audit.change("ROLE_DELETE", "ADMIN_ROLE", roleId.toString(), before, after, reason);
    }

    /** Вернуть удалённую роль (имя должно быть свободно). */
    public AdminRole restoreRole(UUID roleId, String reason) {
        AdminRole role = getRole(roleId);
        if (!role.isDeleted()) return role;
        roles.findByName(role.getName()).ifPresent(r -> {
            throw new ConflictException("ROLE_NAME_TAKEN", "Role already exists: " + role.getName());
        });
        role.restore();
        AdminRole saved = roles.save(role);
        audit.change("ROLE_RESTORE", "ADMIN_ROLE", roleId.toString(), Map.of("deleted", true),
                roleFields(saved, permissionsOf(roleId)), reason);
        return saved;
    }

    public void setPermissions(UUID roleId, Set<String> permissionKeys) {
        AdminRole role = alive(roleId);
        if (role.isSuperAdmin()) {
            throw new FoodSaveException("FORBIDDEN", "Super Admin permissions cannot be restricted");
        }
        validateKeys(permissionKeys);
        Set<String> effective = new TreeSet<>(PermissionCatalog.withImplied(permissionKeys));
        Set<String> before = permissionsOf(roleId);
        permissions.deleteByRoleId(roleId);
        permissions.flush();
        for (String key : effective) {
            permissions.save(new RolePermission(roleId, key));
        }
        audit.change("ROLE_PERMISSIONS_SET", "ADMIN_ROLE", roleId.toString(),
                Map.of("permissions", List.copyOf(before)), Map.of("permissions", List.copyOf(effective)), null);
    }

    public AdminUser upsertAdminUser(UUID userId, String email, UUID roleId) {
        return upsertAdminUser(userId, email, roleId, null, null, null);
    }

    /** Назначить роль (и, если переданы, данные администратора). Удалённого — восстанавливает. */
    public AdminUser upsertAdminUser(UUID userId, String email, UUID roleId,
                                     String firstName, String lastName, String phone) {
        AdminRole role = alive(roleId);
        String contact = email == null ? "" : email.trim().toLowerCase();
        boolean created = users.findById(userId).isEmpty();
        AdminUser u = users.findById(userId).orElseGet(() -> new AdminUser(userId, contact, roleId));
        Map<String, Object> before = created ? null : adminFields(u);
        boolean wasDeleted = u.isDeleted();
        if (wasDeleted) {
            u.restore();
            u.activate();
        }
        u.setRoleId(roleId);
        u.setEmail(contact);
        if (firstName != null || lastName != null || phone != null) {
            u.setProfile(firstName != null ? firstName : u.getFirstName(),
                    lastName != null ? lastName : u.getLastName(),
                    phone != null ? phone : u.getPhone());
        }
        if (created) u.setCreatedBy(currentActorId());
        AdminUser saved = users.save(u);
        audit.change(created ? "ADMIN_USER_CREATE" : wasDeleted ? "ADMIN_USER_RESTORE" : "ADMIN_USER_ROLE_SET",
                "ADMIN_USER", userId.toString(), before, adminFields(saved), "Роль " + role.getName());
        return saved;
    }

    /** Запись нового администратора, чей аккаунт с паролем только что создан: сразу активен. */
    public AdminUser createAdminRecord(UUID userId, String email, UUID roleId,
                                       String firstName, String lastName, String phone) {
        AdminUser u = upsertAdminUser(userId, email, roleId, firstName, lastName, phone);
        u.activate();
        return users.save(u);
    }

    /** Имя и телефон администратора (email меняется только вместе с логином в Keycloak). */
    public AdminUser updateAdminProfile(UUID userId, String firstName, String lastName, String phone) {
        AdminUser u = users.findById(userId)
                .orElseThrow(() -> new NotFoundException("AdminUser", userId.toString()));
        if (u.isDeleted()) throw new ConflictException("ADMIN_DELETED", "Администратор удалён");
        Map<String, Object> before = adminFields(u);
        u.setProfile(firstName, lastName, phone);
        AdminUser saved = users.save(u);
        audit.change("ADMIN_USER_UPDATE", "ADMIN_USER", userId.toString(), before, adminFields(saved), null);
        return saved;
    }

    /**
     * Удалить администратора — мягко: запись остаётся в списке зачёркнутой, роль и права
     * снимаются сразу (шлюз пускает только /api/v1/admin/me/**). Себя нельзя.
     */
    public AdminUser deleteAdminUser(UUID actingAdminId, UUID userId, String reason) {
        if (actingAdminId.equals(userId)) {
            throw new FoodSaveException("FORBIDDEN", "Нельзя удалить самого себя");
        }
        if (reason == null || reason.isBlank()) {
            throw new FoodSaveException("VALIDATION_ERROR", "Укажите причину удаления");
        }
        AdminUser u = users.findById(userId)
                .orElseThrow(() -> new NotFoundException("AdminUser", userId.toString()));
        if (u.isDeleted()) return u;
        Map<String, Object> before = adminFields(u);
        u.deactivate();
        u.markDeleted(actingAdminId, currentActorName(), reason);
        AdminUser saved = users.save(u);
        Map<String, Object> after = adminFields(saved);
        after.put("deletedAt", saved.deletion().getDeletedAt().toString());
        audit.change("ADMIN_USER_DELETE", "ADMIN_USER", userId.toString(), before, after, reason);
        return saved;
    }

    public void changeUserRole(UUID actingAdminId, UUID targetUserId, UUID newRoleId) {
        if (actingAdminId.equals(targetUserId)) {
            throw new FoodSaveException("FORBIDDEN", "Cannot change your own role");
        }
        AdminRole next = alive(newRoleId);
        AdminUser u = users.findById(targetUserId)
                .orElseThrow(() -> new NotFoundException("AdminUser", targetUserId.toString()));
        if (u.isDeleted()) throw new ConflictException("ADMIN_DELETED", "Администратор удалён");
        UUID old = u.getRoleId();
        u.setRoleId(newRoleId);
        users.save(u);
        audit.change("ADMIN_USER_ROLE_CHANGE", "ADMIN_USER", targetUserId.toString(),
                Map.of("role", roleName(old)), Map.of("role", next.getName()), null);
    }

    /**
     * Убрать администратора из роли: он остаётся в команде без роли и без прав
     * (шлюз пускает его только на /api/v1/admin/me/**). Себя убрать нельзя.
     */
    public void removeMember(UUID actingAdminId, UUID roleId, UUID userId) {
        if (actingAdminId.equals(userId)) {
            throw new FoodSaveException("FORBIDDEN", "Cannot change your own role");
        }
        getRole(roleId);
        AdminUser u = users.findById(userId)
                .orElseThrow(() -> new NotFoundException("AdminUser", userId.toString()));
        if (!roleId.equals(u.getRoleId())) {
            throw new ConflictException("NOT_A_MEMBER", "Admin is not a member of this role");
        }
        u.setRoleId(null);
        users.save(u);
        audit.change("ADMIN_USER_ROLE_REMOVE", "ADMIN_USER", userId.toString(),
                Map.of("role", roleName(roleId)), Map.of("role", "—"), null);
    }

    @Transactional(readOnly = true)
    public List<AdminUser> listAdminUsers() {
        return listAdminUsers(true);
    }

    @Transactional(readOnly = true)
    public List<AdminUser> listAdminUsers(boolean includeDeleted) {
        return SoftDeletes.visible(users.findAll(), includeDeleted);
    }

    @Transactional(readOnly = true)
    public Optional<AdminUser> adminUser(UUID userId) {
        return users.findById(userId);
    }

    /** Роль, которую можно менять: удалённая — 409 ROLE_DELETED. */
    private AdminRole alive(UUID roleId) {
        AdminRole role = getRole(roleId);
        if (role.isDeleted()) throw new ConflictException("ROLE_DELETED", "Роль удалена");
        return role;
    }

    private String roleName(UUID roleId) {
        if (roleId == null) return "—";
        return roles.findById(roleId).map(AdminRole::getName).orElse(roleId.toString());
    }

    private static Map<String, Object> roleFields(AdminRole r, Set<String> perms) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", r.getName());
        m.put("description", r.getDescription());
        if (perms != null) m.put("permissions", List.copyOf(perms));
        return m;
    }

    private Map<String, Object> adminFields(AdminUser u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("firstName", u.getFirstName());
        m.put("lastName", u.getLastName());
        m.put("email", u.getEmail());
        m.put("phone", u.getPhone());
        m.put("role", roleName(u.getRoleId()));
        m.put("status", u.getStatus());
        return m;
    }

    private static UUID currentActorId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
    }

    /** Имя текущего администратора для отметки «кто удалил». */
    private String currentActorName() {
        UUID id = currentActorId();
        if (id == null) return "Система";
        return users.findById(id).map(AdminUser::displayName)
                .or(() -> SecurityUtils.currentJwt().map(j -> j.getClaimAsString("email")))
                .orElse(id.toString());
    }

    private static void validateKeys(Set<String> keys) {
        for (String key : keys) {
            if (!PermissionCatalog.KEYS.contains(key)) {
                throw new FoodSaveException("VALIDATION_ERROR", "Unknown permission: " + key);
            }
        }
    }

    private static String requireName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) throw new FoodSaveException("VALIDATION_ERROR", "Role name is required");
        if (trimmed.length() > 64) throw new FoodSaveException("VALIDATION_ERROR", "Role name is too long");
        return trimmed;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
