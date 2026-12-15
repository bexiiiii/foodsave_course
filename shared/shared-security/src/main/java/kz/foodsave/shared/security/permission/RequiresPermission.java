package kz.foodsave.shared.security.permission;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Тонкая (app-level) проверка прав поверх ролей Keycloak.
 * Ключ вида "finance.read", "partner.moderate", "payout.approve".
 * Применяется к admin-endpoint'ам; SUPER_ADMIN всегда проходит.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {
    String value();
}
