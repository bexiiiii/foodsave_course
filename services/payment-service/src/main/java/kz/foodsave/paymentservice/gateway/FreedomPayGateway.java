package kz.foodsave.paymentservice.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * FreedomPay (Merchant API) — приём карточных платежей.
 *
 * <p>Документация: <a href="https://docs.freedompay.kz/">docs.freedompay.kz</a>,
 * <a href="https://freedompay.kz/docs/merchant-api/pay">merchant-api/pay</a>.</p>
 *
 * <p><b>Поток:</b> {@code POST /init_payment.php} (form-urlencoded) → XML с
 * {@code pg_redirect_url}; покупатель платит на стороне FreedomPay; результат
 * приходит POST-form на {@code pg_result_url}; возврат — {@code /revoke.php}.</p>
 *
 * <p><b>Подпись {@code pg_sig}:</b> md5 от {@code script;v1;v2;...;secret_key},
 * где script — имя скрипта (последний сегмент URL без query), а v1..vn — значения
 * всех полей сообщения, отсортированных по имени поля. Само поле {@code pg_sig}
 * в подпись не входит, {@code pg_salt} — входит.</p>
 *
 * <p><b>Split:</b> Merchant API не документирует разделение платежа между
 * несколькими получателями. Вся сумма зачисляется на мерчанта FoodSave,
 * доля партнёра остаётся в нашем partner_ledger и выплачивается через payouts.</p>
 */
@Component
@ConditionalOnProperty(name = "foodsave.payment.provider", havingValue = "freedompay", matchIfMissing = true)
public class FreedomPayGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(FreedomPayGateway.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RestClient http;
    private final String merchantId;
    private final String secretKey;
    private final boolean testMode;
    private final String platformTaxId;
    /** Имя скрипта в подписи входящего webhook — последний сегмент нашего result_url. */
    private final String resultScriptName;
    /** Сколько месяцев живёт профиль карты. Провайдер принимает 1..12. */
    private final int recurringLifetimeMonths;
    /** Сколько у покупателя есть времени на оплату; должно совпадать с TTL заказа. */
    private final java.time.Duration paymentWindow;

    public FreedomPayGateway(@Value("${foodsave.payment.freedompay.base-url}") String baseUrl,
                             @Value("${foodsave.payment.freedompay.merchant-id:}") String merchantId,
                             @Value("${foodsave.payment.freedompay.secret-key:}") String secretKey,
                             @Value("${foodsave.payment.freedompay.recurring-lifetime-months:12}")
                             int recurringLifetimeMonths,
                             @Value("${foodsave.payment.window:15m}") java.time.Duration paymentWindow,
                             @Value("${foodsave.payment.freedompay.test-mode:true}") boolean testMode,
                             @Value("${foodsave.payment.freedompay.platform-tax-id:}") String platformTaxId,
                             @Value("${foodsave.payment.freedompay.result-script-name:freedompay}") String resultScriptName) {
        this.merchantId = merchantId;
        this.secretKey = secretKey;
        this.testMode = testMode;
        this.recurringLifetimeMonths = Math.min(12, Math.max(1, recurringLifetimeMonths));
        this.paymentWindow = paymentWindow;
        this.platformTaxId = platformTaxId;
        this.resultScriptName = resultScriptName;
        String root = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.http = RestClient.builder()
                .baseUrl(root)
                .defaultHeader("Accept", MediaType.APPLICATION_XML_VALUE)
                .build();
        if (secretKey == null || secretKey.isBlank()) {
            log.error("FreedomPay is the active provider but secret-key is empty — "
                    + "payments cannot be signed and callbacks will be rejected. Set FREEDOMPAY_SECRET_KEY.");
        }
    }

    @Override
    public String name() { return "freedompay"; }

    @Override
    public String platformTaxId() { return platformTaxId; }

    // ────────────────────────── initiate ──────────────────────────

    @Override
    public InitiateResult initiate(InitiateRequest req) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("pg_order_id", req.trackingId().toString());
            params.put("pg_merchant_id", merchantId);
            params.put("pg_amount", req.totalAmount().setScale(2, RoundingMode.HALF_UP).toPlainString());
            params.put("pg_currency", req.currency() == null ? "KZT" : req.currency());
            // По спецификации описание допускает до 1024 символов.
            params.put("pg_description", truncate(req.description(), 1024));
            params.put("pg_result_url", req.notificationUrl());
            params.put("pg_success_url", req.returnUrl());
            params.put("pg_failure_url", req.returnUrl());
            params.put("pg_language", "ru");
            if (req.customerEmail() != null && !req.customerEmail().isBlank()) {
                params.put("pg_user_contact_email", req.customerEmail());
            }
            if (req.customerIpAddress() != null && !req.customerIpAddress().isBlank()) {
                params.put("pg_user_ip", req.customerIpAddress());
            }
            if (req.testMode() || testMode) params.put("pg_testing_mode", "1");

            // Окно оплаты на стороне провайдера. Без него у нас заказ снимался
            // по своему таймауту, а заплатить по ссылке было можно и после —
            // деньги списывались за уже отменённый заказ. Значение обязано
            // совпадать с ORDER_PAYMENT_TTL у order-service.
            params.put("pg_lifetime", String.valueOf(paymentWindow.toSeconds()));

            // Повторная отправка того же платежа не должна создавать второй.
            params.put("pg_idempotency_key", req.trackingId().toString());
            // Отдельной привязки карты у FreedomPay нет: токен выдаётся только
            // вместе с успешным платежом, и только если попросить заранее.
            // pg_recurring_lifetime — сколько месяцев профиль живёт, 1..12.
            if (req.saveCard()) {
                params.put("pg_recurring_start", "1");
                params.put("pg_recurring_lifetime", String.valueOf(recurringLifetimeMonths));
            }

            // Split не поддержан Merchant API — фиксируем в логе, деньги идут на мерчанта FoodSave.
            if (req.split() != null && !req.split().isEmpty()) {
                log.debug("FreedomPay has no split API — full amount to merchant, partner share stays in ledger");
            }

            Map<String, String> body = signed("init_payment.php", params);
            String xml = http.post()
                    .uri("/init_payment.php")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(toForm(body))
                    .retrieve()
                    .body(String.class);

            Map<String, String> resp = parseXmlResponse(xml);
            if (!"ok".equalsIgnoreCase(resp.getOrDefault("pg_status", ""))) {
                String code = resp.getOrDefault("pg_error_code", "GATEWAY_ERROR");
                String msg = resp.getOrDefault("pg_error_description", "FreedomPay rejected the payment");
                log.warn("FreedomPay init_payment error code={} msg={}", code, msg);
                return InitiateResult.fail(code, msg);
            }
            String paymentId = resp.get("pg_payment_id");
            String redirectUrl = resp.get("pg_redirect_url");
            if (redirectUrl == null || redirectUrl.isBlank()) {
                return InitiateResult.fail("NO_REDIRECT", "FreedomPay returned no redirect url");
            }
            return InitiateResult.ok(paymentId, redirectUrl);

        } catch (Exception e) {
            log.error("FreedomPay initiate failed: {}", e.getMessage(), e);
            return InitiateResult.fail("INTERNAL", e.getMessage());
        }
    }

    // ────────────────────────── webhook ──────────────────────────

    /**
     * У FreedomPay подпись лежит в самом теле ({@code pg_sig}), заголовка нет —
     * {@code signatureHeader} игнорируется.
     *
     * <p>Без secret-key проверить подпись нечем, поэтому webhook отклоняется:
     * иначе подделанный {@code pg_result=1} пометил бы заказ оплаченным.</p>
     */
    @Override
    public boolean verifyWebhookSignature(byte[] rawBody, String signatureHeader) {
        if (secretKey == null || secretKey.isBlank()) {
            log.error("FreedomPay secret-key not configured — rejecting webhook");
            return false;
        }
        try {
            Map<String, String> fields = parseForm(new String(rawBody, StandardCharsets.UTF_8));
            String received = fields.remove("pg_sig");
            if (received == null || received.isBlank()) return false;
            String expected = signature(resultScriptName, fields);
            boolean ok = MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    received.toLowerCase().getBytes(StandardCharsets.UTF_8));
            if (!ok) log.warn("FreedomPay webhook signature mismatch for order {}", fields.get("pg_order_id"));
            return ok;
        } catch (Exception e) {
            log.warn("FreedomPay webhook signature verification error: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public WebhookEvent parseWebhook(String rawBody) {
        try {
            Map<String, String> f = parseForm(rawBody);
            String paymentId = f.getOrDefault("pg_payment_id", "");
            String trackingId = f.getOrDefault("pg_order_id", "");
            String result = f.getOrDefault("pg_result", "");
            String status = switch (result) {
                case "1" -> "successful";
                case "0" -> "failed";
                default -> "pending";
            };
            BigDecimal amount = f.containsKey("pg_amount")
                    ? new BigDecimal(f.get("pg_amount")) : BigDecimal.ZERO;
            String errCode = f.get("pg_failure_code");
            String errMsg = f.getOrDefault("pg_failure_description", "");
            String externalEventId = "freedompay:" + paymentId + ":" + status;
            // pg_net_amount — сумма за вычетом комиссии эквайера.
            BigDecimal netAmount = null;
            try {
                if (f.containsKey("pg_net_amount")) netAmount = new BigDecimal(f.get("pg_net_amount"));
            } catch (NumberFormatException ignored) {
                // Комиссия — справочная величина, из-за неё вебхук терять нельзя.
            }
            return new WebhookEvent(paymentId, trackingId, status, amount, errCode, errMsg,
                    externalEventId, netAmount, cardTokenOf(f));
        } catch (Exception e) {
            log.warn("FreedomPay webhook parse failed: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Токен карты из ответа провайдера, если платёж шёл с {@code pg_recurring_start}.
     *
     * <p>Маску берём из {@code pg_card_pan} вида {@code 444444******4444}: четыре
     * последние цифры — всё, что нужно показать в списке карт, и всё, что нам
     * разрешено хранить.</p>
     */
    private static PaymentGateway.CardToken cardTokenOf(Map<String, String> f) {
        // В документации поле называется pg_recurring_profile_id; короткое имя
        // встречается в старых примерах, поэтому принимаем оба.
        String profile = f.get("pg_recurring_profile_id");
        if (profile == null || profile.isBlank()) profile = f.get("pg_recurring_profile");
        if (profile == null || profile.isBlank()) return null;

        String pan = f.getOrDefault("pg_card_pan", "");
        String digits = pan.replaceAll("\\D", "");
        String last4 = digits.length() >= 4 ? digits.substring(digits.length() - 4) : null;
        if (last4 == null) return null;   // без маски карту в списке не показать

        Short expMonth = null;
        Short expYear = null;
        String exp = f.getOrDefault("pg_card_exp", "");   // MM/YY либо MMYY
        String expDigits = exp.replaceAll("\\D", "");
        if (expDigits.length() >= 4) {
            try {
                expMonth = Short.valueOf(expDigits.substring(0, 2));
                expYear = Short.valueOf(expDigits.substring(2, 4));
            } catch (NumberFormatException ignored) {
                // Срок — украшение списка, из-за него карту терять не будем.
            }
        }

        return new PaymentGateway.CardToken(profile, brandOf(digits), last4,
                expMonth, expYear, emptyToNull(f.get("pg_card_name")));
    }

    /** Бренд по первой цифре PAN — этого хватает на иконку в списке. */
    private static String brandOf(String digits) {
        if (digits.isEmpty()) return null;
        return switch (digits.charAt(0)) {
            case '4' -> "VISA";
            case '5' -> "MASTERCARD";
            case '6' -> "UNIONPAY";
            default -> null;
        };
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Подписанный XML-ответ, который мерчант обязан вернуть на {@code pg_result_url}.
     * Без него FreedomPay считает нотификацию недоставленной и повторяет её.
     */
    public String webhookAck(String description) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("pg_status", "ok");
        fields.put("pg_description", description == null ? "accepted" : description);
        Map<String, String> signedFields = signed(resultScriptName, fields);
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?><response>");
        signedFields.forEach((k, v) -> xml.append('<').append(k).append('>')
                .append(escapeXml(v)).append("</").append(k).append('>'));
        return xml.append("</response>").toString();
    }

    // ────────────────────────── refund ──────────────────────────

    @Override
    public StatusResult status(String gatewayTransactionId) {
        if (gatewayTransactionId == null || gatewayTransactionId.isBlank()) {
            return StatusResult.unknown();
        }
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("pg_merchant_id", merchantId);
            params.put("pg_payment_id", gatewayTransactionId);

            String xml = http.post()
                    .uri("/get_status3.php")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(toForm(signed("get_status3.php", params)))
                    .retrieve()
                    .body(String.class);

            Map<String, String> resp = parseXmlResponse(xml);
            if (!"ok".equalsIgnoreCase(resp.getOrDefault("pg_status", ""))) {
                log.warn("FreedomPay status query rejected for {}: {}",
                        gatewayTransactionId, resp.get("pg_error_description"));
                return StatusResult.unknown();
            }

            // Поле называется pg_payment_status. Значения: new — покупатель ещё
            // не платил, process — платёж в работе, ok — деньги списаны,
            // failed/rejected — отказ, revoked — возврат.
            String state = resp.getOrDefault("pg_payment_status", "").toLowerCase();
            return switch (state) {
                case "ok", "success", "successful" -> StatusResult.paid(gatewayTransactionId);
                case "failed", "error", "rejected", "expired" -> StatusResult.failed(
                        resp.getOrDefault("pg_failure_code", "PROVIDER_DECLINE"),
                        resp.getOrDefault("pg_failure_description",
                                resp.getOrDefault("pg_error_description", "Платёж отклонён банком")));
                // Возврат деньгами не считаем: заказ по нему не подтверждают.
                case "revoked", "partial_revoked", "refunded" -> StatusResult.failed("REVOKED", "Платёж отменён");
                // new и process — покупатель ещё не закончил, ждём следующий круг.
                default -> StatusResult.pending();
            };
        } catch (Exception e) {
            log.warn("FreedomPay status query failed for {}: {}", gatewayTransactionId, e.getMessage());
            return StatusResult.unknown();
        }
    }

    @Override
    public RefundResult refund(String gatewayTransactionId, BigDecimal amount, String reason) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("pg_merchant_id", merchantId);
            params.put("pg_payment_id", gatewayTransactionId);
            params.put("pg_refund_amount", amount.setScale(2, RoundingMode.HALF_UP).toPlainString());
            if (reason != null && !reason.isBlank()) {
                params.put("pg_comment", truncate(reason, 255));
            }

            String xml = http.post()
                    .uri("/revoke.php")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(toForm(signed("revoke.php", params)))
                    .retrieve()
                    .body(String.class);

            Map<String, String> resp = parseXmlResponse(xml);
            if ("ok".equalsIgnoreCase(resp.getOrDefault("pg_status", ""))) {
                return new RefundResult(true, resp.getOrDefault("pg_payment_id", gatewayTransactionId), null);
            }
            return new RefundResult(false, null,
                    resp.getOrDefault("pg_error_description", "refund rejected by FreedomPay"));
        } catch (Exception e) {
            log.error("FreedomPay refund failed: {}", e.getMessage(), e);
            return new RefundResult(false, null, e.getMessage());
        }
    }

    // ────────────────────────── signature ──────────────────────────

    /** Добавляет к параметрам {@code pg_salt} и {@code pg_sig}. */
    private Map<String, String> signed(String scriptName, Map<String, String> params) {
        Map<String, String> out = new LinkedHashMap<>(params);
        out.put("pg_salt", randomSalt());
        out.put("pg_sig", signature(scriptName, out));
        return out;
    }

    /**
     * md5({@code script;value1;...;valueN;secret_key}), значения отсортированы
     * по имени поля; {@code pg_sig} исключается.
     */
    private String signature(String scriptName, Map<String, String> params) {
        TreeMap<String, String> sorted = new TreeMap<>(params);
        sorted.remove("pg_sig");
        StringBuilder sb = new StringBuilder(scriptName);
        for (String value : sorted.values()) {
            sb.append(';').append(value == null ? "" : value);
        }
        sb.append(';').append(secretKey);
        return md5Hex(sb.toString());
    }

    private static String md5Hex(String s) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }

    private static String randomSalt() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // ────────────────────────── helpers ──────────────────────────

    private static MultiValueMap<String, String> toForm(Map<String, String> params) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        params.forEach(form::add);
        return form;
    }

    /** Разбор {@code application/x-www-form-urlencoded} тела webhook. */
    private static Map<String, String> parseForm(String body) {
        Map<String, String> out = new LinkedHashMap<>();
        if (body == null || body.isBlank()) return out;
        for (String pair : body.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            out.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return out;
    }

    /** Плоский разбор XML-ответа: имя элемента → текст первого совпадения. */
    private static Map<String, String> parseXmlResponse(String xml) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        if (xml == null || xml.isBlank()) return out;
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        Document doc = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        NodeList children = doc.getDocumentElement().getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() != Node.ELEMENT_NODE) continue;
            Element el = (Element) node;
            out.putIfAbsent(el.getTagName(), el.getTextContent().trim());
        }
        return out;
    }

    private static String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** Только для тестов подписи. */
    List<String> debugSignatureValues(Map<String, String> params) {
        return new ArrayList<>(new TreeMap<>(params).values());
    }
}
