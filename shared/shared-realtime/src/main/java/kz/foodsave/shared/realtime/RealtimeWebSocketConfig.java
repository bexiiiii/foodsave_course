package kz.foodsave.shared.realtime;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * Переиспользуемый STOMP-брокер. Активируется только в сервисах, которые
 * подключили shared-realtime И выставили foodsave.realtime.enabled=true.
 *
 * Topics:
 *   /topic/partner/{partnerId}/orders  — алерт партнёру о новом заказе
 *   /topic/admin/live-ops              — лента Live Operations
 */
@Configuration
@ConditionalOnProperty(prefix = "foodsave.realtime", name = "enabled", havingValue = "true")
@EnableWebSocketMessageBroker
public class RealtimeWebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOriginPatterns("*").withSockJS();
        registry.addEndpoint("/ws").setAllowedOriginPatterns("*");
    }
}
