package kz.foodsave.userservice.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kz.foodsave.userservice.application.SessionTouchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;

/**
 * Filter, который обновляет last_seen_at в user_sessions при каждом authenticated request.
 *
 * Для производительности используется Redis throttle: туч обновляется максимум раз в 60s
 * на user. Реальный UPDATE отправляется в БД через SessionTouchService.
 *
 * Чтобы избежать N запросов в БД при burst — touch отправляется async из этого фильтра
 * только если прошло > 60s с последнего touch (хранится в Redis ключе session:touch:{userId}).
 */
@Component
public class SessionTouchFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SessionTouchFilter.class);
    private static final Duration THROTTLE = Duration.ofSeconds(60);
    private static final String KEY_PREFIX = "session:touch:";

    private final StringRedisTemplate redis;
    private final SessionTouchService touchService;

    public SessionTouchFilter(StringRedisTemplate redis, SessionTouchService touchService) {
        this.redis = redis;
        this.touchService = touchService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        try {
            UUID userId = currentUserId();
            if (userId != null) {
                String key = KEY_PREFIX + userId;
                Boolean firstTouchInWindow = redis.opsForValue().setIfAbsent(key, "1", THROTTLE);
                if (Boolean.TRUE.equals(firstTouchInWindow)) {
                    // touch async — не блокируем request
                    String appContext = req.getHeader("X-App-Context");
                    String appVersion = req.getHeader("X-App-Version");
                    String userAgent = req.getHeader("User-Agent");
                    String ip = req.getRemoteAddr();
                    touchService.touchAsync(userId, appContext, appVersion, userAgent, ip);
                }
            }
        } catch (Exception e) {
            log.debug("session touch failed (non-blocking): {}", e.getMessage());
        }
        chain.doFilter(req, res);
    }

    private static UUID currentUserId() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (!(a instanceof JwtAuthenticationToken jat)) return null;
        Jwt jwt = jat.getToken();
        try { return UUID.fromString(jwt.getSubject()); }
        catch (Exception e) { return null; }
    }
}
