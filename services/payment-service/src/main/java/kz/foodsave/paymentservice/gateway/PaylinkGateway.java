package kz.foodsave.paymentservice.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Paylink.kz Card API adapter — Phase 2.2 (Sprint A: «продукт работает»).
 *
 * <p>Документация: https://docs.paylink.kz/ru/</p>
 *
 * <p>Использует Split Payments v2 (additional_data.split): полная сумма
 * списывается с покупателя одной транзакцией, Paylink распределяет на
 * recipients по tax_id на стадии settlement.</p>
 *
 * <p><b>Auth:</b> HTTP Basic (shop_id : secret_key).</p>
 *
 * <p><b>Webhook signature:</b> RSA-SHA256, заголовок {@code Content-Signature},
 * publicKey shop'а из dashboard. Проверяется на сыром body (без re-JSON).</p>
 */
@Component
@ConditionalOnProperty(name = "foodsave.payment.provider", havingValue = "paylink")
public class PaylinkGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(PaylinkGateway.class);
    private static final BigDecimal CENTS = new BigDecimal("100");

    private final RestClient http;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String shopId;
    private final String secretKey;
    private final boolean testMode;
    private final String platformTaxId;
    private final PublicKey webhookPublicKey;

    public PaylinkGateway(ObjectMapper mapper,
                          @Value("${foodsave.payment.paylink.base-url}") String baseUrl,
                          @Value("${foodsave.payment.paylink.shop-id:}") String shopId,
                          @Value("${foodsave.payment.paylink.secret-key:}") String secretKey,
                          @Value("${foodsave.payment.paylink.public-key:}") String publicKeyPem,
                          @Value("${foodsave.payment.paylink.test-mode:true}") boolean testMode,
                          @Value("${foodsave.payment.paylink.platform-tax-id:}") String platformTaxId) {
        this.mapper = mapper;
        this.baseUrl = baseUrl;
        this.shopId = shopId;
        this.secretKey = secretKey;
        this.testMode = testMode;
        this.platformTaxId = platformTaxId;
        this.webhookPublicKey = parsePublicKey(publicKeyPem);
        this.http = RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", basicAuthHeader(shopId, secretKey))
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader("Accept", MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    public String name() { return "paylink"; }

    // ────────────────────────── initiate ──────────────────────────

    @Override
    public InitiateResult initiate(InitiateRequest req) {
        try {
            ObjectNode root = mapper.createObjectNode();
            ObjectNode request = root.putObject("request");

            long amountCents = req.totalAmount().multiply(CENTS).longValueExact();
            request.put("amount", amountCents);
            request.put("currency", req.currency() == null ? "KZT" : req.currency());
            request.put("description", truncate(req.description(), 255));
            request.put("tracking_id", req.trackingId().toString());
            request.put("return_url", req.returnUrl());
            request.put("notification_url", req.notificationUrl());
            request.put("language", "ru");
            if (req.testMode() || testMode) request.put("test", true);

            if (req.customerEmail() != null || req.customerIpAddress() != null) {
                ObjectNode customer = request.putObject("customer");
                if (req.customerEmail() != null) customer.put("email", req.customerEmail());
                if (req.customerIpAddress() != null) customer.put("ip", req.customerIpAddress());
            }

            // Google Pay / Apple Pay: токен с устройства проходит насквозь.
            // Paylink (bePaid-семейство) ждёт request.payment_method.type +
            // request.<google_pay|apple_pay>.token (token — JSON-объект SDK).
            if (req.wallet() != null && req.wallet().token() != null
                    && !req.wallet().token().isBlank()) {
                String walletType = req.wallet().type();   // "google_pay" | "apple_pay"
                request.putObject("payment_method").put("type", walletType);
                ObjectNode walletNode = request.putObject(walletType);
                JsonNode tokenNode;
                try {
                    tokenNode = mapper.readTree(req.wallet().token());
                } catch (Exception parseFail) {
                    tokenNode = null;
                }
                if (tokenNode != null && tokenNode.isContainerNode()) {
                    walletNode.set("token", tokenNode);
                } else {
                    walletNode.put("token", req.wallet().token());
                }
            }

            ObjectNode additional = request.putObject("additional_data");
            if (req.split() != null && !req.split().isEmpty()) {
                ArrayNode split = additional.putArray("split");
                for (SplitRecipient r : req.split()) {
                    ObjectNode item = split.addObject();
                    item.put("tax_id", r.taxId());
                    item.put("amount", r.amount().multiply(CENTS).longValueExact());
                    if (r.companyName() != null) item.put("company_name", r.companyName());
                }
            }

            String responseBody = http.post()
                    .uri("/transactions/payments")
                    .body(mapper.writeValueAsString(root))
                    .retrieve()
                    .body(String.class);

            JsonNode resp = mapper.readTree(responseBody == null ? "{}" : responseBody);
            JsonNode tx = resp.path("transaction");
            String txUid = tx.path("uid").asText("");
            String redirectUrl = tx.path("redirect_url").asText(null);
            String status = tx.path("status").asText("");

            // По docs: "successful" / "failed" / "incomplete" (требует 3DS redirect)
            if (redirectUrl != null && !redirectUrl.isBlank()) {
                return InitiateResult.ok(txUid, redirectUrl);
            }
            if ("successful".equalsIgnoreCase(status)) {
                return InitiateResult.ok(txUid, null);
            }
            String errCode = tx.path("code").asText(null);
            String errMsg = tx.path("friendly_message").asText(tx.path("message").asText("unknown"));
            return InitiateResult.fail(errCode, errMsg);

        } catch (HttpClientErrorException e) {
            log.warn("Paylink 4xx: {} body={}", e.getStatusCode(), e.getResponseBodyAsString());
            return InitiateResult.fail("CLIENT_ERROR", e.getStatusCode().toString());
        } catch (HttpServerErrorException e) {
            log.warn("Paylink 5xx: {}", e.getStatusCode());
            return InitiateResult.fail("GATEWAY_ERROR", "Paylink unavailable");
        } catch (Exception e) {
            log.error("Paylink initiate failed: {}", e.getMessage(), e);
            return InitiateResult.fail("INTERNAL", e.getMessage());
        }
    }

    // ────────────────────────── webhook ──────────────────────────

    @Override
    public boolean verifyWebhookSignature(byte[] rawBody, String signatureHeader) {
        if (webhookPublicKey == null) {
            log.error("Paylink public key not configured — rejecting webhook. " +
                    "Set FOODSAVE_PAYMENT_PAYLINK_PUBLIC_KEY.");
            return false;
        }
        if (signatureHeader == null || signatureHeader.isBlank()) return false;
        try {
            byte[] signatureBytes = Base64.getDecoder().decode(signatureHeader);
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(webhookPublicKey);
            verifier.update(rawBody);
            return verifier.verify(signatureBytes);
        } catch (Exception e) {
            log.warn("Paylink webhook signature verification error: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public WebhookEvent parseWebhook(String rawBody) {
        try {
            JsonNode root = mapper.readTree(rawBody);
            JsonNode tx = root.path("transaction");
            String txUid = tx.path("uid").asText("");
            String trackingId = tx.path("tracking_id").asText("");
            String status = tx.path("status").asText("");
            long amountCents = tx.path("amount").asLong(0);
            BigDecimal amount = new BigDecimal(amountCents).divide(CENTS);
            String errCode = tx.path("code").asText(null);
            String errMsg = tx.path("friendly_message").asText(tx.path("message").asText(""));
            String externalEventId = "paylink:" + txUid + ":" + status;
            // Токен карты Paylink здесь не разбираем: провайдер из оплаты выведен,
            // адаптер остаётся только ради возможного отката.
            return new WebhookEvent(txUid, trackingId, status, amount, errCode, errMsg,
                    externalEventId, null, null);
        } catch (Exception e) {
            log.warn("Paylink webhook parse failed: {}", e.getMessage());
            return null;
        }
    }

    // ────────────────────────── refund ──────────────────────────

    @Override
    public StatusResult status(String gatewayTransactionId) {
        // Paylink опрашивать нечем: у адаптера нет ручки статуса, и выдумывать
        // ответ нельзя — «неизвестно» честнее, платёж просто останется ждать вебхук.
        return StatusResult.unknown();
    }

    @Override
    public RefundResult refund(String gatewayTransactionId, BigDecimal amount, String reason) {
        try {
            ObjectNode root = mapper.createObjectNode();
            ObjectNode request = root.putObject("request");
            request.put("parent_uid", gatewayTransactionId);
            request.put("amount", amount.multiply(CENTS).longValueExact());
            request.put("reason", truncate(reason, 255));

            String responseBody = http.post()
                    .uri("/transactions/refunds")
                    .body(mapper.writeValueAsString(root))
                    .retrieve()
                    .body(String.class);

            JsonNode resp = mapper.readTree(responseBody == null ? "{}" : responseBody);
            JsonNode tx = resp.path("transaction");
            String status = tx.path("status").asText("");
            if ("successful".equalsIgnoreCase(status)) {
                return new RefundResult(true, tx.path("uid").asText(""), null);
            }
            return new RefundResult(false, null, tx.path("friendly_message").asText("refund failed"));
        } catch (Exception e) {
            log.error("Paylink refund failed: {}", e.getMessage(), e);
            return new RefundResult(false, null, e.getMessage());
        }
    }

    // ────────────────────────── helpers ──────────────────────────

    @Override
    public String platformTaxId() { return platformTaxId; }

    private static String basicAuthHeader(String user, String pass) {
        String creds = user + ":" + pass;
        return "Basic " + Base64.getEncoder().encodeToString(creds.getBytes(StandardCharsets.UTF_8));
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static PublicKey parsePublicKey(String pem) {
        if (pem == null || pem.isBlank()) return null;
        try {
            String clean = pem
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] der = Base64.getDecoder().decode(clean);
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception e) {
            LoggerFactory.getLogger(PaylinkGateway.class)
                    .warn("Failed to parse Paylink public key: {}", e.getMessage());
            return null;
        }
    }
}
