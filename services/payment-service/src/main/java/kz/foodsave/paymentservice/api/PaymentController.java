package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.paymentservice.application.OrderPaymentGuard;
import kz.foodsave.paymentservice.application.PaymentService;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
@Tag(name = "Payments")
public class PaymentController {

    private final PaymentService service;
    private final OrderPaymentGuard orderGuard;

    public PaymentController(PaymentService service, OrderPaymentGuard orderGuard) {
        this.service = service;
        this.orderGuard = orderGuard;
    }

    public record InitiateRequest(
            @NotNull UUID orderId,
            @NotNull UUID partnerId,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @Size(max = 320) String customerEmail,
            /** CARD (default) | SAVED_CARD | GOOGLE_PAY | APPLE_PAY | CASH */
            Payment.PaymentMethod paymentMethod,
            /** Зашифрованный wallet-токен SDK; обязателен для GOOGLE_PAY/APPLE_PAY */
            String walletToken,
            /** Запомнить карту: токен придёт вместе с успешной оплатой. */
            boolean saveCard
    ) {}

    public record InitiateResponse(
            UUID paymentId, String status, String redirectUrl,
            BigDecimal amount, BigDecimal partnerAmount, BigDecimal platformAmount,
            Payment.PaymentMethod paymentMethod
    ) {}

    public record RefundRequest(@NotNull @DecimalMin("0.01") BigDecimal amount, String reason) {}

    public record PaymentResponse(
            UUID id, UUID orderId, UUID partnerId,
            BigDecimal amount, BigDecimal partnerAmount, BigDecimal platformAmount,
            /** Удержано эквайером. Долю партнёра не уменьшает — платит платформа. */
            BigDecimal providerFee,
            /** platformAmount за вычетом эквайринга: столько платформа заработала на самом деле. */
            BigDecimal platformNetAmount,
            Payment.PaymentMethod paymentMethod,
            Payment.Status status, String redirectUrl,
            Instant initiatedAt, Instant completedAt
    ) {
        static PaymentResponse from(Payment p) {
            BigDecimal fee = p.getProviderFee();
            BigDecimal net = p.getPlatformAmount() == null ? null
                    : p.getPlatformAmount().subtract(fee == null ? BigDecimal.ZERO : fee);
            return new PaymentResponse(p.getId(), p.getOrderId(), p.getPartnerId(),
                    p.getAmount(), p.getPartnerAmount(), p.getPlatformAmount(),
                    fee, net,
                    p.getPaymentMethod(),
                    p.getStatus(), p.getRedirectUrl(),
                    p.getInitiatedAt(), p.getCompletedAt());
        }
    }

    @Operation(summary = "Список доступных способов оплаты")
    @GetMapping("/methods")
    public ResponseEntity<List<String>> methods() {
        return ResponseEntity.ok(service.availableMethods().stream()
                .map(Enum::name)
                .toList());
    }

    @Operation(summary = "Initiate payment (called by order-service after order created)")
    @PostMapping("/initiate")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<InitiateResponse> initiate(
            // Необязателен: повтор и так схлопывается по orderId — на один заказ
            // один активный платёж. Без заголовка приложение получало 400.
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody InitiateRequest req,
            HttpServletRequest http) {
        UUID customerId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        orderGuard.verify(req.orderId(), customerId, req.partnerId(), req.amount());

        PaymentService.InitiateOutcome res = service.initiate(new PaymentService.InitiateInput(
                req.orderId(), customerId, req.partnerId(), req.amount(),
                req.customerEmail(), http.getRemoteAddr(),
                req.paymentMethod(), req.walletToken(), req.saveCard()
        ));
        Payment p = res.payment();
        return ResponseEntity.ok(new InitiateResponse(
                p.getId(), p.getStatus().name(), p.getRedirectUrl(),
                p.getAmount(), p.getPartnerAmount(), p.getPlatformAmount(),
                p.getPaymentMethod()
        ));
    }

    @Operation(summary = "Get payment status")
    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<PaymentResponse> get(@PathVariable UUID id) {
        // Раньше любой вошедший читал любой платёж по id. Теперь — свой или финансы/админ.
        Payment p = service.byId(id);
        boolean staff = SecurityUtils.hasRole("ADMIN") || SecurityUtils.hasRole("SUPER_ADMIN")
                || SecurityUtils.hasRole("FINANCE_MANAGER");
        String me = SecurityUtils.currentKeycloakId().orElse("");
        if (!staff && (p.getCustomerId() == null || !p.getCustomerId().toString().equals(me))) {
            throw new kz.foodsave.shared.domain.exception.NotFoundException("Payment", id.toString());
        }
        return ResponseEntity.ok(PaymentResponse.from(p));
    }

    @Operation(summary = "Refund (ADMIN)")
    @PostMapping("/{id}/refund")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
    public ResponseEntity<Void> refund(@PathVariable UUID id, @Valid @RequestBody RefundRequest req) {
        service.refund(id, req.amount(), req.reason());
        return ResponseEntity.noContent().build();
    }

    // ────────────────────────── Webhook ──────────────────────────

    /**
     * Страница, на которую платёжный провайдер возвращает покупателя после оплаты.
     *
     * <p>Раньше {@code pg_success_url} указывал на dev.foodsave.kz — домен, где
     * никакого веб-приложения нет: путь уходил в шлюз, тот требовал Bearer, и
     * человек после успешной оплаты видел голый 401. Отдаём простую страницу
     * с результатом и ссылкой обратно в приложение.</p>
     *
     * <p>Без токена: браузер покупателя возвращается сюда по редиректу от
     * провайдера, никакой сессии у него нет. Наружу отдаётся только статус
     * платежа по его же идентификатору — ни сумм, ни данных карты.</p>
     */
    @Operation(summary = "Страница возврата после оплаты (открывается провайдером, без JWT)")
    @GetMapping(value = "/return", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> paymentReturn(
            @RequestParam(required = false) UUID payment,
            @RequestParam(name = "pg_result", required = false) String providerResult) {

        String state = "unknown";
        if (payment != null) {
            try {
                state = switch (service.byId(payment).getStatus()) {
                    case SUCCESS -> "success";
                    case FAILED, EXPIRED -> "failed";
                    // Вебхук приходит отдельным запросом и может чуть опоздать:
                    // показываем «обрабатываем», а не выдуманный отказ.
                    case PENDING, REDIRECT -> "pending";
                    case REFUNDED -> "refunded";
                };
            } catch (Exception e) {
                state = "unknown";
            }
        } else if ("0".equals(providerResult)) {
            state = "failed";
        }

        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(returnPage(state, payment));
    }

    private static String returnPage(String state, UUID payment) {
        String title = switch (state) {
            case "success" -> "Оплата прошла";
            case "failed" -> "Оплата не прошла";
            case "pending" -> "Проверяем оплату";
            case "refunded" -> "Платёж возвращён";
            default -> "Статус платежа неизвестен";
        };
        String text = switch (state) {
            case "success" -> "Заказ подтверждён. Код выдачи появится в приложении.";
            case "failed" -> "Деньги не списаны. Попробуйте оплатить заказ ещё раз.";
            case "pending" -> "Банк ещё не прислал подтверждение. Обычно это занимает несколько секунд.";
            case "refunded" -> "Деньги вернутся на карту в течение нескольких дней.";
            default -> "Откройте приложение — там актуальный статус заказа.";
        };
        String accent = "success".equals(state) ? "#40916c" : "failed".equals(state) ? "#f04438" : "#414651";
        String deepLink = payment == null ? "foodsave://orders" : "foodsave://orders?payment=" + payment;

        return """
                <!doctype html><html lang="ru"><head>
                <meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>%s</title>
                <style>
                  body{margin:0;min-height:100vh;display:grid;place-items:center;background:#fff;
                       font:400 16px/24px -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;color:#181d27}
                  main{max-width:460px;padding:32px;text-align:center}
                  h1{font-size:24px;line-height:32px;font-weight:600;margin:0 0 8px;color:%s}
                  p{color:#717680;margin:0 0 32px}
                  a{display:block;height:44px;line-height:44px;border-radius:12px;background:#40916c;
                    color:#fff;font-weight:600;text-decoration:none}
                </style></head><body><main>
                <h1>%s</h1><p>%s</p><a href="%s">Вернуться в приложение</a>
                </main></body></html>
                """.formatted(title, accent, title, text, deepLink);
    }

    @Operation(summary = "FreedomPay result_url callback (no JWT, pg_sig verified)")
    @PostMapping(value = "/webhook/freedompay",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> freedomPayWebhook(@RequestBody byte[] rawBody) {
        String body = new String(rawBody, StandardCharsets.UTF_8);
        try {
            service.handleWebhook("freedompay", body, null, rawBody);
            return ResponseEntity.ok(service.webhookAck("accepted"));
        } catch (FoodSaveException e) {
            if ("WEBHOOK_BAD_SIGNATURE".equals(e.getCode())) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("bad signature");
            }
            throw e;
        }
    }

    @Operation(summary = "Paylink webhook callback (no JWT, RSA signature verified)")
    @PostMapping(value = "/webhook/paylink", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> paylinkWebhook(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = "Content-Signature", required = false) String signature) {
        try {
            String body = new String(rawBody, StandardCharsets.UTF_8);
            service.handleWebhook("paylink", body, signature, rawBody);
            return ResponseEntity.ok("ok");
        } catch (FoodSaveException e) {
            if ("WEBHOOK_BAD_SIGNATURE".equals(e.getCode())) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("bad signature");
            }
            throw e;
        }
    }
}
