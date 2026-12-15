package kz.foodsave.orderservice.config;

import kz.foodsave.shared.security.KeycloakJwtAuthConverter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.security.Principal;
import java.util.Set;

/**
 * Авторизация STOMP поверх /ws/orders.
 *
 * <ul>
 *   <li>CONNECT: пользователь берётся из рукопожатия (заголовок Authorization —
 *   так подключается партнёрское приложение) или из STOMP-заголовка
 *   {@code Authorization: Bearer <jwt>} во фрейме CONNECT — браузер не умеет
 *   ставить заголовки на WebSocket, поэтому админка передаёт токен так.
 *   Без валидного токена соединение отклоняется.</li>
 *   <li>SUBSCRIBE на {@code /topic/admin/**} — только ADMIN / SUPER_ADMIN /
 *   SUPPORT_MANAGER (как у {@code AdminOrderController}). Шаблоны подписки
 *   ({@code /topic/**}) простой брокер понимает как wildcard — их разрешаем
 *   только админам, иначе через них читался бы админский топик.</li>
 *   <li>SEND в {@code /topic/**} запрещён всем: туда пишет только сервер, иначе
 *   клиент мог бы подсунуть фальшивый заказ в чужой топик.</li>
 * </ul>
 */
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    static final String ADMIN_TOPIC_PREFIX = "/topic/admin";
    static final Set<String> ADMIN_AUTHORITIES = Set.of("ROLE_ADMIN", "ROLE_SUPER_ADMIN", "ROLE_SUPPORT_MANAGER");

    private final ObjectProvider<JwtDecoder> jwtDecoder;
    private final KeycloakJwtAuthConverter converter;

    public StompAuthChannelInterceptor(ObjectProvider<JwtDecoder> jwtDecoder, KeycloakJwtAuthConverter converter) {
        this.jwtDecoder = jwtDecoder;
        this.converter = converter;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (acc == null || acc.getCommand() == null) return message;
        StompCommand cmd = acc.getCommand();
        if (cmd == StompCommand.CONNECT || cmd == StompCommand.STOMP) {
            String token = bearer(acc.getFirstNativeHeader("Authorization"));
            if (token == null) token = bearer(acc.getFirstNativeHeader("authorization"));
            if (token != null) {
                JwtDecoder decoder = jwtDecoder.getIfAvailable();
                if (decoder == null) throw new MessageDeliveryException("Unauthorized");
                try {
                    acc.setUser(converter.convert(decoder.decode(token)));
                } catch (RuntimeException e) {
                    throw new MessageDeliveryException("Unauthorized");
                }
            }
            if (acc.getUser() == null) throw new MessageDeliveryException("Unauthorized");
        } else if (cmd == StompCommand.SUBSCRIBE) {
            if (!maySubscribe(acc.getDestination(), acc.getUser())) {
                throw new MessageDeliveryException("Forbidden destination " + acc.getDestination());
            }
        } else if (cmd == StompCommand.SEND) {
            String dest = acc.getDestination();
            if (dest == null || dest.startsWith("/topic")) {
                throw new MessageDeliveryException("Forbidden destination " + dest);
            }
        }
        return message;
    }

    static boolean maySubscribe(String destination, Principal user) {
        if (destination == null || user == null) return false;
        if (isAdmin(user)) return true;
        boolean pattern = destination.contains("*") || destination.contains("?")
                || destination.contains("{") || destination.contains("..");
        return !pattern && !destination.startsWith(ADMIN_TOPIC_PREFIX);
    }

    static boolean isAdmin(Principal user) {
        return user instanceof Authentication a
                && a.getAuthorities().stream().anyMatch(ga -> ADMIN_AUTHORITIES.contains(ga.getAuthority()));
    }

    private static String bearer(String header) {
        if (header == null) return null;
        String h = header.trim();
        if (h.regionMatches(true, 0, "Bearer ", 0, 7)) h = h.substring(7).trim();
        return h.isEmpty() ? null : h;
    }
}
