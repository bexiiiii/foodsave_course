package kz.foodsave.notificationservice.sender;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.notificationservice.domain.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Mobizon SMS sender (https://mobizon.kz/help/api-docs).
 * В dev-режиме — лог, иначе вызов Mobizon API.
 */
@Component
public class SmsSender implements ChannelSender {

    private static final Logger log = LoggerFactory.getLogger(SmsSender.class);

    private final boolean dryRun;
    private final String apiKey;
    private final String fromName;
    private final RestClient http = RestClient.builder().build();
    private final ObjectMapper mapper = new ObjectMapper();

    public SmsSender(@Value("${foodsave.notification.sms.dry-run:true}") boolean dryRun,
                     @Value("${foodsave.notification.sms.mobizon-key:}") String apiKey,
                     @Value("${foodsave.notification.sms.from:FoodSave}") String fromName) {
        this.dryRun = dryRun;
        this.apiKey = apiKey;
        this.fromName = fromName;
    }

    @Override public Channel channel() { return Channel.SMS; }

    @Override
    public String send(String phone, String title, String body) {
        if (dryRun || apiKey.isBlank()) {
            log.info("[SMS-DRYRUN] phone={} text='{}'", mask(phone), body);
            return "dryrun-" + UUID.randomUUID();
        }
        try {
            String url = "https://api.mobizon.kz/service/Message/SendSMSMessage"
                    + "?apiKey=" + apiKey
                    + "&recipient=" + URLEncoder.encode(phone, StandardCharsets.UTF_8)
                    + "&text=" + URLEncoder.encode(body, StandardCharsets.UTF_8)
                    + "&from=" + URLEncoder.encode(fromName, StandardCharsets.UTF_8);
            String response = http.get().uri(url).retrieve().body(String.class);
            JsonNode root = mapper.readTree(response == null ? "{}" : response);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                throw new RuntimeException("Mobizon error: " + root.path("message").asText());
            }
            return root.path("data").path("messageId").asText("ok");
        } catch (Exception e) {
            throw new RuntimeException("Mobizon send failed: " + e.getMessage(), e);
        }
    }

    private static String mask(String phone) {
        if (phone == null || phone.length() < 4) return "***";
        return phone.substring(0, 4) + "****" + phone.substring(phone.length() - 2);
    }
}
