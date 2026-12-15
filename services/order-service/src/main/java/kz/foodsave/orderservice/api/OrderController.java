package kz.foodsave.orderservice.api;

import kz.foodsave.orderservice.domain.Order;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.orderservice.api.dto.OrderDtos;
import kz.foodsave.orderservice.application.OrderService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.shared.security.idempotency.IdempotencyService;
import kz.foodsave.shared.security.idempotency.IdempotentResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestHeader;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Orders")
public class OrderController {

    private static final String ENDPOINT = "POST /api/v1/orders";
    private static final Duration IDEM_TTL = Duration.ofHours(24);

    private final OrderService orders;
    private final IdempotencyService idempotency;
    private final ObjectMapper mapper;

    public OrderController(OrderService orders, ObjectProvider<IdempotencyService> idempotency, ObjectMapper mapper) {
        this.orders = orders;
        this.idempotency = idempotency.getIfAvailable(NoopIdempotencyService::new);
        this.mapper = mapper;
    }

    private static class NoopIdempotencyService implements IdempotencyService {
        @Override
        public Optional<IdempotentResponse> findByKey(String key, String actorId, String endpoint) {
            return Optional.empty();
        }

        @Override
        public void save(String key, String actorId, String endpoint, String requestHash,
                         String responseBody, Duration ttl) {
        }
    }

    @Operation(summary = "Создать заказ (покупатель). Требуется заголовок Idempotency-Key.",
            description = """
                    Резервирует бокс и создаёт заказ в статусе PENDING, после чего инициирует
                    платёж. В ответе приходит `paymentUrl` — покупателя нужно отправить туда.

                    Заказ **не подтверждён** и кода выдачи ещё нет: и то и другое появляется
                    только после того, как платёжный провайдер пришлёт подтверждение списания
                    (`GET /api/v1/orders/{id}` → status CONFIRMED, затем `GET /{id}/code`).
                    Если оплату не завершить за 15 минут, заказ отменяется, а бокс
                    возвращается в продажу.
                    """)
    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderDtos.OrderResponse> create(
            @Parameter(description = "Replay-safe ключ — клиент должен генерить uuid", required = true)
            @RequestHeader(value = "Idempotency-Key", required = true) String idempotencyKey,
            @Parameter(description = "Стабильный идентификатор одной checkout-сессии")
            @RequestHeader(value = "X-Checkout-Id", required = false) String checkoutId,
            @Valid @RequestBody OrderDtos.CreateOrderRequest req) {
        UUID customerId = currentUserId();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Idempotency-Key header is required");
        }
        String reqHash = sha256(req);
        Optional<IdempotentResponse> cached =
                idempotency.findByKey(idempotencyKey, customerId.toString(), ENDPOINT);
        if (cached.isPresent()) {
            if (!idempotency.matches(cached.get(), reqHash)) {
                // тот же ключ с другим payload — клиентская ошибка
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).build();
            }
            return ResponseEntity.ok(deserialize(cached.get().responseBody()));
        }

        String locale = SecurityUtils.currentLocale().orElse("ru");
        OrderService.CreatedOrder created = orders.create(customerId, req, locale, checkoutId);
        OrderDtos.OrderResponse resp = OrderDtos.OrderResponse.from(created.order(), created.paymentUrl());
        idempotency.save(idempotencyKey, customerId.toString(), ENDPOINT,
                reqHash, serialize(resp), IDEM_TTL);
        return ResponseEntity.ok(resp);
    }

    private String sha256(Object o) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(mapper.writeValueAsString(o).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String serialize(Object o) {
        try { return mapper.writeValueAsString(o); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private OrderDtos.OrderResponse deserialize(String s) {
        try { return mapper.readValue(s, OrderDtos.OrderResponse.class); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    @Operation(summary = "Детали заказа")
    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<OrderDtos.OrderResponse> get(@PathVariable UUID id) {
        // Раньше хватало любого входа: зная id, можно было прочитать чужой заказ (суммы,
        // комиссию, покупателя). Теперь — только свой, как в /summary и /code; партнёры
        // смотрят заказы через /partner/me/{id}.
        Order o = orders.byId(id);
        boolean admin = SecurityUtils.hasRole("ADMIN") || SecurityUtils.hasRole("SUPER_ADMIN");
        if (!admin && !o.getCustomerId().equals(currentUserId())) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        return ResponseEntity.ok(OrderDtos.OrderResponse.from(o));
    }

    @Operation(summary = "Мои заказы (покупатель). status=ACTIVE|COMPLETED|CANCELLED — фильтр")
    @GetMapping("/my")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<Page<OrderDtos.OrderResponse>> my(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String status,
            // Приложение сортировку не передаёт — без значения по умолчанию
            // база отдавала заказы в произвольном порядке, свежие терялись внизу.
            @org.springframework.data.web.PageableDefault(sort = "createdAt",
                    direction = org.springframework.data.domain.Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(orders.myOrderRows(currentUserId(), status, pageable));
    }

    @Operation(summary = "Сводка заказа: статус-история, суммы, окно выдачи, флаги canReorder/canReview")
    @GetMapping("/{id}/summary")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderDtos.OrderSummaryResponse> summary(@PathVariable UUID id) {
        return ResponseEntity.ok(orders.summary(currentUserId(), id));
    }

    @Operation(summary = "Отменить заказ")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderDtos.OrderResponse> cancel(
            @PathVariable UUID id,
            @RequestBody(required = false) OrderDtos.CancelRequest body) {
        String reasonCode = body == null ? null : body.reasonCode();
        String comment = body == null ? null : body.comment();
        return ResponseEntity.ok(OrderDtos.OrderResponse.from(
                orders.cancel(currentUserId(), id, reasonCode, comment)));
    }

    @Operation(summary = "Получить код заказа для самовывоза")
    @GetMapping("/{id}/code")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderDtos.CodeResponse> code(@PathVariable UUID id) {
        return ResponseEntity.ok(orders.getCode(currentUserId(), id));
    }

    @Operation(summary = "QR-токен самовывоза (покупатель). Основной способ выдачи.")
    @GetMapping("/{id}/pickup-token")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderDtos.PickupTokenResponse> pickupToken(@PathVariable UUID id) {
        return ResponseEntity.ok(orders.getPickupToken(currentUserId(), id));
    }

    @Operation(summary = "Партнёр валидирует код заказа")
    @PostMapping("/validate-code")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.ValidateResponse> validateCode(
            @Valid @RequestBody OrderDtos.ValidateCodeRequest req) {
        UUID partnerId = currentPartnerId();
        return ResponseEntity.ok(orders.validateCode(partnerId, req.code()));
    }

    @Operation(summary = "Партнёр отмечает заказ как готовый к выдаче")
    @PostMapping("/{id}/ready")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.OrderResponse> markReady(@PathVariable UUID id) {
        return ResponseEntity.ok(OrderDtos.OrderResponse.from(orders.markReady(currentPartnerId(), id)));
    }

    @Operation(
            summary = "Заказы моего заведения",
            description = """
                    Страница заказов для таблицы в кабинете, свежие сверху.

                    Кроме самого заказа возвращает подписи, которых в нём нет:
                    имя и телефон покупателя, название купленного бокса. Иначе
                    таблица показывала бы голые uuid, а клиенту пришлось бы
                    добирать их двумя запросами на каждую строку.

                    Если user-service или box-service недоступны, подписи приходят
                    пустыми, а список — всё равно.
                    """)
    @GetMapping("/partner/me")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<Page<OrderDtos.PartnerOrderRow>> partnerOrders(Pageable pageable) {
        boolean owner = SecurityUtils.hasRole("PARTNER") || SecurityUtils.hasRole("PARTNER_OWNER");
        return ResponseEntity.ok(orders.partnerOrderRows(currentPartnerId(), pageable, owner));
    }

    @Operation(summary = "Карточка заказа для заведения: контакты клиента, код выдачи, история статусов")
    @GetMapping("/partner/me/{id}")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.PartnerOrderDetailResponse> partnerOrderDetail(@PathVariable UUID id) {
        boolean owner = SecurityUtils.hasRole("PARTNER") || SecurityUtils.hasRole("PARTNER_OWNER");
        return ResponseEntity.ok(orders.partnerOrderDetail(currentPartnerId(), id, owner));
    }

    @Operation(summary = "Заведение отменяет заказ (например, товар закончился)")
    @PostMapping("/partner/me/{id}/cancel")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.OrderResponse> partnerCancel(
            @PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String reason) {
        return ResponseEntity.ok(OrderDtos.OrderResponse.from(orders.partnerCancel(currentPartnerId(), id, reason)));
    }

    @Operation(summary = "Заведение отмечает: покупатель не пришёл",
            description = "Доступно через 30 минут после начала окна выдачи для оплаченного "
                    + "или собранного заказа. Наличный бокс возвращается в продажу; деньги не возвращаются.")
    @PostMapping("/partner/me/{id}/no-show")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.OrderResponse> partnerNoShow(@PathVariable UUID id) {
        return ResponseEntity.ok(OrderDtos.OrderResponse.from(orders.partnerNoShow(currentPartnerId(), id)));
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
