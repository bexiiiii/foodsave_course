package kz.foodsave.shared.security.permission;

import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.aspectj.lang.reflect.MethodSignature;
import org.aspectj.lang.JoinPoint;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Применяет @RequiresPermission. SUPER_ADMIN всегда проходит. При отсутствии права —
 * 403 PERMISSION_DENIED (UI рисует lock). Реальный источник прав — PermissionChecker.
 */
@Aspect
@Component
public class PermissionAspect {

    private final PermissionChecker checker;

    public PermissionAspect(ObjectProvider<PermissionChecker> provider) {
        this.checker = provider.getIfAvailable(AllowAllPermissionChecker::new);
    }

    @Before("@annotation(kz.foodsave.shared.security.permission.RequiresPermission) "
            + "|| @within(kz.foodsave.shared.security.permission.RequiresPermission)")
    public void check(JoinPoint jp) {
        if (SecurityUtils.hasRole("SUPER_ADMIN")) return;

        RequiresPermission ann = resolve(jp);
        if (ann == null) return;

        UUID adminId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No admin principal"));
        if (!checker.hasPermission(adminId, ann.value())) {
            throw new FoodSaveException("PERMISSION_DENIED",
                    "Missing permission: " + ann.value());
        }
    }

    private RequiresPermission resolve(JoinPoint jp) {
        MethodSignature sig = (MethodSignature) jp.getSignature();
        RequiresPermission m = sig.getMethod().getAnnotation(RequiresPermission.class);
        if (m != null) return m;
        return jp.getTarget().getClass().getAnnotation(RequiresPermission.class);
    }

    @Configuration
    public static class DefaultCheckerConfig {
        @Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(PermissionChecker.class)
        public PermissionChecker allowAllPermissionChecker() {
            return new AllowAllPermissionChecker();
        }
    }
}
