package kz.foodsave.notificationservice.sender;

import kz.foodsave.notificationservice.domain.Channel;

import java.util.Map;

public interface ChannelSender {
    Channel channel();

    /**
     * @return providerMessageId на успехе, либо null
     * @throws RuntimeException если отправка не удалась
     */
    String send(String target, String title, String body);

    /**
     * Push с data-payload — notificationId и deepLink, чтобы клиент при тапе
     * знал, какую именно запись во входящих открыли (для аналитики и для
     * прямой навигации без похода в /me/notifications). SMS/email это не
     * умеют, поэтому по умолчанию просто падает на {@link #send}.
     */
    default String send(String target, String title, String body, Map<String, String> data) {
        return send(target, title, body);
    }
}
