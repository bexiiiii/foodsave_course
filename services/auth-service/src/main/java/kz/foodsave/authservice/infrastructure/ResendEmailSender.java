package kz.foodsave.authservice.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Resend transactional email — используется для Email OTP.
 *
 * <p>Docs: https://resend.com/docs/api-reference/emails/send-email</p>
 * <p>POST https://api.resend.com/emails, header {@code Authorization: Bearer re_...}</p>
 */
@Component
public class ResendEmailSender {

    private static final Logger log = LoggerFactory.getLogger(ResendEmailSender.class);
    private static final String RESEND_URL = "https://api.resend.com/emails";

    private final RestClient http;
    private final ObjectMapper mapper;
    private final String apiKey;
    private final String senderName;
    private final String senderEmail;
    private final boolean dryRun;

    public ResendEmailSender(ObjectMapper mapper,
                             @Value("${foodsave.email.resend.api-key:}") String apiKey,
                             @Value("${foodsave.email.resend.sender-name:FoodSave}") String senderName,
                             @Value("${foodsave.email.resend.sender-email:no-reply@foodsave.kz}") String senderEmail,
                             @Value("${foodsave.email.resend.dry-run:true}") boolean dryRun) {
        this.mapper = mapper;
        this.apiKey = apiKey;
        this.senderName = senderName;
        this.senderEmail = senderEmail;
        this.dryRun = dryRun;
        this.http = RestClient.builder().baseUrl(RESEND_URL).build();
    }

    /** Отправить OTP-код на email. */
    public void sendOtp(String toEmail, String code, String locale) {
        if (dryRun || apiKey.isBlank()) {
            log.info("[RESEND-DRYRUN] OTP email → {} code={} (set foodsave.email.resend.api-key in prod)",
                    maskEmail(toEmail), code);
            return;
        }
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("from", senderName + " <" + senderEmail + ">");
            body.putArray("to").add(toEmail);
            body.put("subject", subject(locale));
            body.put("html", htmlBody(code, locale));

            http.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(mapper.writeValueAsString(body))
                    .retrieve()
                    .toBodilessEntity();
            log.info("OTP email sent via Resend to {}", maskEmail(toEmail));
        } catch (Exception e) {
            log.error("Resend send failed: {}", e.getMessage());
            throw new FoodSaveException("EMAIL_SEND_FAILED", "Could not send OTP email");
        }
    }

    /**
     * Короткое письмо-уведомление (заявка заведения принята / отклонена).
     * Ошибка отправки не роняет вызывающую операцию — только пишется в лог.
     */
    public void sendNotice(String toEmail, String subject, String heading, String text) {
        if (toEmail == null || toEmail.isBlank()) return;
        if (dryRun || apiKey.isBlank()) {
            log.info("[RESEND-DRYRUN] notice email → {} subject='{}'", maskEmail(toEmail), subject);
            return;
        }
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("from", senderName + " <" + senderEmail + ">");
            body.putArray("to").add(toEmail);
            body.put("subject", subject);
            body.put("html", """
                <div style="font-family:Inter,Arial,sans-serif;max-width:480px;margin:auto">
                  <h2 style="color:#047857">FoodSave</h2>
                  <h3>%s</h3>
                  <p style="white-space:pre-line">%s</p>
                </div>
                """.formatted(escape(heading), escape(text)));
            http.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(mapper.writeValueAsString(body))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Notice email sent via Resend to {}", maskEmail(toEmail));
        } catch (Exception e) {
            log.warn("Resend notice send failed: {}", e.getMessage());
        }
    }

    /**
     * Приглашение в команду заведения с кнопкой-ссылкой. В отличие от
     * {@link #sendNotice}, ошибку отправки не глотаем: владелец должен узнать,
     * что письмо не ушло, и отправить его ещё раз.
     */
    public void sendStaffInvitation(String toEmail, String partnerName, String roleTitle, String link) {
        if (toEmail == null || toEmail.isBlank()) {
            throw new FoodSaveException("EMAIL_SEND_FAILED", "Не указан email");
        }
        if (link == null || !(link.startsWith("https://") || link.startsWith("http://"))) {
            throw new FoodSaveException("EMAIL_SEND_FAILED", "Некорректная ссылка приглашения");
        }
        String name = partnerName == null || partnerName.isBlank() ? "заведения" : partnerName;
        String subject = "Вас пригласили в команду «" + name + "» в FoodSave";
        if (dryRun || apiKey.isBlank()) {
            // В dry-run ссылку пишем в лог — иначе на dev приглашение не принять.
            log.info("[RESEND-DRYRUN] staff invitation → {} link={}", maskEmail(toEmail), link);
            return;
        }
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("from", senderName + " <" + senderEmail + ">");
            body.putArray("to").add(toEmail);
            body.put("subject", subject);
            body.put("html", staffInvitationHtml(name, roleTitle, link));
            http.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(mapper.writeValueAsString(body))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Staff invitation email sent via Resend to {}", maskEmail(toEmail));
        } catch (Exception e) {
            log.warn("Resend staff invitation send failed: {}", e.getMessage());
            throw new FoodSaveException("EMAIL_SEND_FAILED", "Не удалось отправить письмо");
        }
    }

    /** Всё подставляемое экранируется: имя заведения задаёт владелец, ссылка уходит в href. */
    static String staffInvitationHtml(String partnerName, String roleTitle, String link) {
        String role = roleTitle == null || roleTitle.isBlank() ? "Сотрудник" : roleTitle;
        return """
            <div style="font-family:Inter,Arial,sans-serif;max-width:480px;margin:auto">
              <h2 style="color:#047857">FoodSave</h2>
              <h3>Вас пригласили в команду «%s» в FoodSave</h3>
              <p>Роль: <b>%s</b></p>
              <p style="margin:24px 0">
                <a href="%s" style="background:#047857;color:#ffffff;text-decoration:none;
                   padding:12px 20px;border-radius:8px;display:inline-block;font-weight:600">Принять приглашение</a>
              </p>
              <p style="color:#6B7280;font-size:13px">Ссылка действует 72 часа. Если кнопка не открывается,
                скопируйте адрес в браузер:<br><a href="%s" style="color:#047857;word-break:break-all">%s</a></p>
              <p style="color:#6B7280;font-size:13px">Если вы не ждали этого письма — просто проигнорируйте его.</p>
            </div>
            """.formatted(escape(partnerName), escape(role), escape(link), escape(link), escape(link));
    }

    private static String escape(String v) {
        if (v == null) return "";
        return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String subject(String locale) {
        return switch (locale == null ? "ru" : locale) {
            case "kz" -> "FoodSave растау коды";
            case "en" -> "Your FoodSave verification code";
            default -> "Код подтверждения FoodSave";
        };
    }

    private static String htmlBody(String code, String locale) {
        String label = switch (locale == null ? "ru" : locale) {
            case "kz" -> "Сіздің растау кодыңыз";
            case "en" -> "Your verification code";
            default -> "Ваш код подтверждения";
        };
        return """
            <div style="font-family:Inter,Arial,sans-serif;max-width:480px;margin:auto">
              <h2 style="color:#047857">FoodSave</h2>
              <p>%s:</p>
              <div style="font-size:32px;font-weight:700;letter-spacing:8px;color:#047857;
                          background:#ECFDF5;padding:16px;text-align:center;border-radius:8px">%s</div>
              <p style="color:#6B7280;font-size:13px">Код действителен 5 минут. Никому его не сообщайте.</p>
            </div>
            """.formatted(label, code);
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return "***";
        return email.charAt(0) + "***" + email.substring(at);
    }
}
