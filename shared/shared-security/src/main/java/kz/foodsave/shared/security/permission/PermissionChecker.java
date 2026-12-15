package kz.foodsave.shared.security.permission;

import java.util.UUID;

/**
 * Источник истины app-level прав. Реализуется (опционально) сервисом, у которого
 * есть gRPC-клиент к admin-platform-service. Если бина нет — действует
 * {@link AllowAllPermissionChecker} (только роли Keycloak охраняют).
 */
public interface PermissionChecker {
    boolean hasPermission(UUID adminUserId, String permissionKey);
}
