package kz.foodsave.notificationservice.sender;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import kz.foodsave.notificationservice.domain.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;

/**
 * Email канал через Resend transactional API.
 * POST https://api.resend.com/emails, header {@code Authorization: Bearer re_...}.
 *
 * dry-run по умолчанию — реальная отправка при заданном {@code foodsave.notification.email.resend.api-key}.
 */
@Component
public class EmailSender implements ChannelSender {

    private static final Logger log = LoggerFactory.getLogger(EmailSender.class);
    private static final String RESEND_URL = "https://api.resend.com/emails";

    private final boolean dryRun;
    private final String apiKey;
    private final String senderName;
    private final String senderEmail;
    private final RestClient http;
    private final ObjectMapper mapper;

    public EmailSender(@Value("${foodsave.notification.email.dry-run:true}") boolean dryRun,
                       @Value("${foodsave.notification.email.resend.api-key:}") String apiKey,
                       @Value("${foodsave.notification.email.resend.sender-name:FoodSave}") String senderName,
                       @Value("${foodsave.notification.email.from:no-reply@foodsave.kz}") String senderEmail,
                       ObjectMapper mapper) {
        this.dryRun = dryRun;
        this.apiKey = apiKey;
        this.senderName = senderName;
        this.senderEmail = senderEmail;
        this.mapper = mapper;
        this.http = RestClient.builder().baseUrl(RESEND_URL).build();
    }

    @Override public Channel channel() { return Channel.EMAIL; }

    @Override
    public String send(String to, String title, String body) {
        if (dryRun || apiKey.isBlank()) {
            log.info("[RESEND-EMAIL-DRYRUN] to={} subj='{}'", to, title);
            return "dryrun-" + UUID.randomUUID();
        }
        try {
            ObjectNode root = mapper.createObjectNode();
            root.put("from", senderName + " <" + senderEmail + ">");
            root.putArray("to").add(to);
            root.put("subject", title == null ? "FoodSave" : title);
            root.put("html", body);

            http.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(mapper.writeValueAsString(root))
                    .retrieve()
                    .toBodilessEntity();
            return "resend-ok";
        } catch (Exception e) {
            throw new RuntimeException("Resend email send failed: " + e.getMessage(), e);
        }
    }
}
