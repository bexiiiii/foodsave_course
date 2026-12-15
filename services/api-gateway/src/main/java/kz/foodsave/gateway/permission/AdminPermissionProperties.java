package kz.foodsave.gateway.permission;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Проверка прав кастомных ролей на /api/v1/admin/** (см. {@link AdminPermissionFilter}).
 *
 * @param enabled          выключатель на случай аварии (FOODSAVE_ADMIN_PERMISSIONS_ENABLED=false)
 * @param adminPlatformUrl откуда брать права: GET {url}/api/v1/admin/me/permissions
 * @param cacheTtl         сколько держать права токена в Redis
 * @param timeout          таймаут Redis и admin-platform
 * @param rules            таблица «метод + путь → право»; первое совпадение побеждает
 */
@ConfigurationProperties("foodsave.admin-permissions")
public record AdminPermissionProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("http://localhost:8099") String adminPlatformUrl,
        @DefaultValue("60s") Duration cacheTtl,
        @DefaultValue("2s") Duration timeout,
        List<Rule> rules) {

    public AdminPermissionProperties {
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    /**
     * Строка таблицы.
     *
     * @param method     GET (вместе с HEAD), POST, PUT, PATCH, DELETE, список через запятую или * — любой
     * @param pattern    путь: * или {name} — один сегмент, ** — сколько угодно сегментов (и ни одного)
     * @param permission ключ из PermissionCatalog (admin-platform-service)
     */
    public record Rule(String method, String pattern, String permission) {}
}
