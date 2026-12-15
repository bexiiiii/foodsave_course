package kz.foodsave.userservice.application;

import kz.foodsave.userservice.domain.UserSession;
import kz.foodsave.userservice.domain.UserSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@EnableAsync
public class SessionTouchService {

    private static final Logger log = LoggerFactory.getLogger(SessionTouchService.class);

    private final UserSessionRepository sessions;

    public SessionTouchService(UserSessionRepository sessions) {
        this.sessions = sessions;
    }

    /**
     * Async — не блокирует основной request. Если у пользователя несколько активных
     * сессий — touch'аем самую свежую с подходящим app_context.
     * Если сессии нет — создаём (lazy registration).
     */
    @Async
    @Transactional
    public void touchAsync(UUID userId, String appContext, String appVersion, String userAgent, String ip) {
        try {
            List<UserSession> active = sessions.findByUserIdAndRevokedAtIsNull(userId);
            String ctx = appContext == null || appContext.isBlank() ? "CUSTOMER" : appContext;

            Optional<UserSession> match = active.stream()
                    .filter(s -> ctx.equalsIgnoreCase(s.getAppContext()))
                    .findFirst();

            if (match.isPresent()) {
                UserSession s = match.get();
                s.touch();
                sessions.save(s);
            } else {
                // Lazy create — первая активность в этом контексте
                UserSession s = new UserSession(
                        userId,
                        truncate(userAgent, 255),
                        deriveOs(userAgent),
                        truncate(appVersion, 32),
                        ctx,
                        ip,
                        userAgent
                );
                sessions.save(s);
                log.debug("session created lazy: user={} context={}", userId, ctx);
            }
        } catch (Exception e) {
            log.warn("session touch async failed for {}: {}", userId, e.getMessage());
        }
    }

    private static String deriveOs(String userAgent) {
        if (userAgent == null) return null;
        String ua = userAgent.toLowerCase();
        if (ua.contains("android")) return "Android";
        if (ua.contains("iphone") || ua.contains("ipad")) return "iOS";
        if (ua.contains("windows")) return "Windows";
        if (ua.contains("mac os")) return "macOS";
        if (ua.contains("linux")) return "Linux";
        return "Unknown";
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
