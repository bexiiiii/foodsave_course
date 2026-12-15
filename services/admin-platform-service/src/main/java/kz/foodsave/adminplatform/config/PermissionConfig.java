package kz.foodsave.adminplatform.config;

import kz.foodsave.adminplatform.application.RoleService;
import kz.foodsave.shared.security.permission.PermissionChecker;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Реальный in-process PermissionChecker для admin-platform (его собственные @RequiresPermission). */
@Configuration
public class PermissionConfig {

    @Bean
    public PermissionChecker permissionChecker(RoleService roles) {
        return roles::hasPermissionForUser;
    }
}
