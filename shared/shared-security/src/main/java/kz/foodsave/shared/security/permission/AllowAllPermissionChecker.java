package kz.foodsave.shared.security.permission;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Дефолт: пропускает всё (контроль остаётся на ролях Keycloak через @PreAuthorize).
 * Подключается только если сервис НЕ предоставил настоящий {@link PermissionChecker}.
 */
public class AllowAllPermissionChecker implements PermissionChecker {

    private static final Logger log = LoggerFactory.getLogger(AllowAllPermissionChecker.class);

    @Override
    public boolean hasPermission(UUID adminUserId, String permissionKey) {
        log.debug("AllowAllPermissionChecker: permission '{}' not enforced (no gRPC checker bean)", permissionKey);
        return true;
    }
}
