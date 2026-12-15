package kz.foodsave.gateway.permission;

import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;

import java.util.Set;

/** Откуда фильтр берёт права администратора. */
public interface AdminPermissionSource {

    /**
     * Права владельца токена ("*" = всё).
     * Ошибка {@link Unavailable} — права узнать не удалось (admin-platform недоступен).
     */
    Mono<Set<String>> permissions(Jwt jwt, String authorization);

    final class Unavailable extends RuntimeException {
        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
