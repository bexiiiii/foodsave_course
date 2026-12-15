package kz.foodsave.shared.security;

import java.util.Arrays;
import java.util.Locale;

/**
 * Секреты подписи (step-up, QR-токен выдачи, гостевая корзина) раньше читались
 * из свойств, которые на сервере никто не задавал, и в проде тихо работали на
 * значении по умолчанию из исходников — подпись подделывалась. В профиле prod
 * сервис теперь не стартует, пока секрет не задан.
 */
public final class Secrets {

    private Secrets() {}

    public static String require(String value, String envName, String activeProfiles) {
        boolean prod = activeProfiles != null && Arrays.stream(activeProfiles.split(","))
                .map(String::trim).anyMatch("prod"::equals);
        if (prod && isPlaceholder(value)) {
            throw new IllegalStateException(envName + " must be set to a real secret in production");
        }
        return value;
    }

    static boolean isPlaceholder(String value) {
        if (value == null || value.isBlank() || value.length() < 16) return true;
        String v = value.toLowerCase(Locale.ROOT);
        return v.contains("change-me") || v.contains("change-in-prod") || v.startsWith("dev-");
    }
}
