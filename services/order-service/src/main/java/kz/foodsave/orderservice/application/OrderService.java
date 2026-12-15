package kz.foodsave.orderservice.application;

import kz.foodsave.orderservice.api.dto.OrderDtos;
import kz.foodsave.orderservice.domain.Order;
import kz.foodsave.orderservice.domain.OrderRepository;
import kz.foodsave.orderservice.domain.OrderStatus;
import kz.foodsave.orderservice.domain.OrderStatusHistory;
import kz.foodsave.orderservice.domain.OrderStatusHistoryRepository;
import kz.foodsave.orderservice.grpc.GrpcClients;
import kz.foodsave.orderservice.legacy.LegacyBridge;
import kz.foodsave.orderservice.legacy.LegacyOrderLinks;
import kz.foodsave.proto.box.BoxResponse;
import kz.foodsave.proto.box.GetBoxRequest;
import kz.foodsave.proto.box.ReleaseBoxRequest;
import kz.foodsave.proto.box.ReserveBoxRequest;
import kz.foodsave.proto.box.ReserveBoxResponse;
import kz.foodsave.proto.commission.CalculateRequest;
import kz.foodsave.proto.commission.CommissionResponse;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.proto.partner.PartnerStatus;
import kz.foodsave.proto.user.GetUserRequest;
import kz.foodsave.proto.user.UserResponse;
import kz.foodsave.shared.domain.event.order.OrderCreatedEvent;
import kz.foodsave.shared.domain.event.order.PickupReminderEvent;
import kz.foodsave.shared.domain.event.order.OrderStatusChangedEvent;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.RabbitExchanges;
import kz.foodsave.shared.messaging.outbox.OutboxPublisher;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private static final BigDecimal CENTS = new BigDecimal("100");

    private final OrderRepository repo;
    private final OrderStatusHistoryRepository statusHistory;
    private final GrpcClients grpc;
    private final OrderCodeGenerator codes;
    private final CodeValidationRateLimiter rateLimiter;
    private final OutboxPublisher outbox;
    private final SimpMessagingTemplate ws;
    private final kz.foodsave.orderservice.metrics.OrderMetrics metrics;
    private final PickupTokenService pickupTokens;
    private final LegacyBridge legacy;
    private final LegacyOrderLinks legacyLinks;
    private final AdminOrderLabels adminLabels;
    private final kz.foodsave.shared.domain.audit.AuditLogRepository auditLog;

    @Value("${foodsave.order.cash-only:true}")
    private boolean cashOnly;

    public OrderService(OrderRepository repo,
                        OrderStatusHistoryRepository statusHistory,
                        GrpcClients grpc,
                        OrderCodeGenerator codes,
                        CodeValidationRateLimiter rateLimiter,
                        OutboxPublisher outbox,
                        SimpMessagingTemplate ws,
                        kz.foodsave.orderservice.metrics.OrderMetrics metrics,
                        PickupTokenService pickupTokens,
                        LegacyBridge legacy,
                        LegacyOrderLinks legacyLinks,
                        AdminOrderLabels adminLabels,
                        kz.foodsave.shared.domain.audit.AuditLogRepository auditLog) {
        this.repo = repo;
        this.statusHistory = statusHistory;
        this.grpc = grpc;
        this.codes = codes;
        this.rateLimiter = rateLimiter;
        this.outbox = outbox;
        this.ws = ws;
        this.metrics = metrics;
        this.pickupTokens = pickupTokens;
        this.legacy = legacy;
        this.legacyLinks = legacyLinks;
        this.adminLabels = adminLabels;
        this.auditLog = auditLog;
    }

    @Transactional
    public CreatedOrder create(UUID customerId, OrderDtos.CreateOrderRequest req, String locale) {
        return create(customerId, req, locale, null);
    }

    /**
     * `checkoutId` is created once by the checkout screen and passed through
     * every order in that attempt. It is observability context only: order
     * creation remains guarded by the server-side idempotency key.
     */
    @Transactional
    public CreatedOrder create(UUID customerId, OrderDtos.CreateOrderRequest req, String locale,
                                String checkoutId) {
        if (req.quantity() <= 0 || req.quantity() > 20) {
            throw new FoodSaveException("BAD_REQUEST", "quantity must be between 1 and 20");
        }
        UserResponse customer = assertBookingAllowed(customerId, locale);
        // 1. Получить бокс
        BoxResponse box = grpc.box().withDeadlineAfter(10, TimeUnit.SECONDS)
                .getBox(GetBoxRequest.newBuilder().setBoxId(req.boxId().toString()).build());
        if (!"AVAILABLE".equals(box.getStatus())) {
            throw new ConflictException("Box is not available: " + box.getStatus());
        }
        if (box.getQuantityAvailable() < req.quantity()
                || toInstant(box.getPickupWindowEnd()).isBefore(Instant.now())) {
            throw new ConflictException("Box stock or pickup window is no longer available");
        }
        UUID partnerId = UUID.fromString(box.getPartnerId());
        // Бокс из старого бэкенда (mini-app): остатком владеет старая БД. Без моста
        // продать его нельзя — иначе один бокс купят и тут, и в mini-app.
        // Сюда же относятся боксы новой платформы, выгруженные в mini-app (legacy_box_links).
        Long linkedProduct = LegacyBridge.isLegacyBox(req.boxId()) ? null
                : legacyLinks.productOfBox(req.boxId()).orElse(null);
        boolean legacyBox = LegacyBridge.isLegacyBox(req.boxId()) || linkedProduct != null;
        if (legacyBox && !legacy.isEnabled()) {
            throw new ConflictException("Box stock or pickup window is no longer available");
        }

        // 2. Партнёр должен быть ACTIVE
        PartnerResponse partner = grpc.partner().withDeadlineAfter(10, TimeUnit.SECONDS)
                .getPartner(GetPartnerRequest.newBuilder().setId(partnerId.toString()).build());
        if (partner.getStatus() != PartnerStatus.ACTIVE) {
            throw new ConflictException("Partner is not active");
        }

        // 3. Расчёт комиссии (входящая сумма в копейках/тиынах)
        long unitCents = box.getPriceCents();
        long totalCents = unitCents * req.quantity();
        CommissionResponse comm = grpc.commission().withDeadlineAfter(10, TimeUnit.SECONDS)
                .calculateCommission(CalculateRequest.newBuilder()
                        .setPartnerId(partnerId.toString())
                        .setOrderAmountCents(totalCents)
                        .build());

        String payMethod = req.paymentMethod() == null || req.paymentMethod().isBlank()
                ? "CASH" : req.paymentMethod().trim().toUpperCase(Locale.ROOT);
        // Проверяем до резерва: иначе отказ оставлял бокс (и остаток в mini-app) занятым.
        if (cashOnly && !"CASH".equals(payMethod)) {
            throw new FoodSaveException("PAYMENT_METHOD_UNAVAILABLE",
                    "Сейчас доступна только оплата наличными при получении");
        }

        // 4. Атомарная резервация
        UUID orderId = UUID.randomUUID();
        ReserveBoxResponse reserve = grpc.box().withDeadlineAfter(10, TimeUnit.SECONDS)
                .reserveBox(ReserveBoxRequest.newBuilder()
                        .setBoxId(req.boxId().toString())
                        .setOrderId(orderId.toString())
                        .setQuantity(req.quantity())
                        .build());
        if (!reserve.getSuccess()) {
            throw new ConflictException(reserve.getErrorMessage().isBlank()
                    ? "Reservation failed" : reserve.getErrorMessage());
        }
        if (legacyBox) {
            reserveInLegacy(orderId, req, partnerId, totalCents, box, payMethod, customerId, customer, linkedProduct);
        }

        // 5. Сохранить заказ в PENDING (платёж добавим в Phase 2.2 финал)
        BigDecimal total = new BigDecimal(totalCents).divide(CENTS);
        BigDecimal partnerAmt = new BigDecimal(comm.getPartnerAmountCents()).divide(CENTS);
        BigDecimal platformAmt = new BigDecimal(comm.getPlatformAmountCents()).divide(CENTS);
        BigDecimal rate = BigDecimal.valueOf(comm.getRateApplied());

        Instant pickupStart = toInstant(box.getPickupWindowStart());
        Instant pickupEnd = toInstant(box.getPickupWindowEnd());

        Order order = new Order(customerId, partnerId, req.boxId(), req.quantity(),
                total, partnerAmt, platformAmt, rate, pickupStart, pickupEnd, locale);
        order.setCheckoutId(checkoutId);
        // вручную задаём id, чтобы id == зарезервированный orderId
        try {
            var idField = Order.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(order, orderId);
        } catch (ReflectiveOperationException e) {
            // safety net — не должно случиться
            throw new RuntimeException(e);
        }
        // id проставлен вручную, поэтому save() выполняет merge и возвращает managed-копию:
        // работать дальше нужно именно с ней, иначе confirm()/setPaymentId() уйдут в detached
        // объект и заказ навсегда останется PENDING без кода выдачи.
        order = repo.save(order);
        recordStatus(order, null, "SYSTEM", "CREATED");

        // 6. Платёж. При онлайн-оплате заказ остаётся PENDING: код выдачи и уведомления появятся
        // только после payment.completed. При оплате наличными платёж сразу SUCCESS,
        // а заказ сразу подтверждается (CONFIRMED).
        String paymentUrl = null;
        order.setPaymentMethod(payMethod);
        try {
            kz.foodsave.proto.payment.PaymentResponse pay =
                    grpc.payment().withDeadlineAfter(10, TimeUnit.SECONDS)
                            .initiatePayment(kz.foodsave.proto.payment.InitiateRequest.newBuilder()
                                    .setOrderId(orderId.toString())
                                    .setCustomerId(customerId.toString())
                                    .setPartnerId(partnerId.toString())
                                    .setAmountCents(totalCents)
                                    .setSaveCard(req.saveCard())
                                    .setPaymentMethod(payMethod)
                                    .build());
            order.setPaymentId(UUID.fromString(pay.getId()));
            paymentUrl = pay.getPaymentUrl();

            if ("SUCCESS".equalsIgnoreCase(pay.getStatus())) {
                // Оплата наличными подтверждена сразу — генерируем код выдачи и уведомляем заведение
                confirmInternal(order);
                notifyPartnerNewOrder(order);
                publishCreated(order);
                metrics.onCreated(order);
                log.info("order {} CONFIRMED immediately for payment method {}", orderId, payMethod);
            }
        } catch (Exception e) {
            log.error("payment initiate failed for order {}: {}", orderId, e.getMessage());
            releaseBox(order);
            // Платёж мог уже провестись в payment-service (наличные: SUCCESS + комиссия в долг
            // партнёру), а заказ сейчас откатится. Без компенсации оставались «висящий» платёж
            // и долг за несуществующий заказ.
            compensatePayment(order.getPaymentId(), order.getId(), totalCents);
            throw new FoodSaveException("PAYMENT_INIT_FAILED",
                    "Не удалось начать оплату, попробуйте ещё раз");
        }
        if (!"CASH".equalsIgnoreCase(payMethod) && (paymentUrl == null || paymentUrl.isBlank())) {
            log.error("payment {} returned no redirect url for order {}", order.getPaymentId(), orderId);
            releaseBox(order);
            throw new FoodSaveException("PAYMENT_INIT_FAILED",
                    "Платёжный провайдер не вернул ссылку на оплату");
        }
        return new CreatedOrder(order, paymentUrl == null ? "" : paymentUrl);
    }

    /**
     * Наличный заказ, который так и не выдали: покупатель ничего не заплатил,
     * значит и комиссии FoodSave с него нет. Комиссия записывается долгом ещё
     * при оформлении, поэтому закрываем наличный платёж «возвратом» — для CASH
     * payment-service только снимает начисленную комиссию, шлюз не трогает.
     */
    private void releaseCashCommission(Order o) {
        if (!"CASH".equalsIgnoreCase(o.getPaymentMethod()) || o.getTotalAmount() == null) return;
        compensatePayment(o.getPaymentId(), o.getId(), o.getTotalAmount().multiply(CENTS).longValueExact());
    }

    /** Отменяет уже проведённый платёж заказа, который не будет создан. Ошибки только логируем. */
    private void compensatePayment(UUID paymentId, UUID orderId, long totalCents) {
        if (paymentId == null) return;
        try {
            grpc.payment().withDeadlineAfter(10, TimeUnit.SECONDS)
                    .processRefund(kz.foodsave.proto.payment.RefundRequest.newBuilder()
                            .setPaymentId(paymentId.toString())
                            .setAmountCents(totalCents)
                            .setReason("order " + orderId + " not fulfilled")
                            .build());
            log.warn("payment {} compensated for order {}", paymentId, orderId);
        } catch (Exception ex) {
            log.error("payment {} for order {} NOT compensated — fix manually: {}", paymentId, orderId, ex.getMessage());
        }
    }

    /**
     * Резерв в старом бэкенде (остаток + заказ, который видит заведение в mini-app).
     * Fail closed: не получилось — снимаем бронь в box-service и отказываем так же,
     * как при закончившемся остатке. Если транзакция создания потом откатится,
     * заказ в старой БД отменяется (afterCompletion), а на крайний случай его
     * подберёт {@code LegacyOrderReconciler.sweepOrphans}.
     */
    private void reserveInLegacy(UUID orderId, OrderDtos.CreateOrderRequest req, UUID partnerId, long totalCents,
                                 BoxResponse box, String payMethod, UUID customerId, UserResponse customer,
                                 Long linkedProduct) {
        long legacyOrderId;
        try {
            LegacyBridge.Customer buyer = new LegacyBridge.Customer(customerId, emptyToNull(customer.getFirstName()),
                    emptyToNull(customer.getLastName()), emptyToNull(customer.getPhone()),
                    emptyToNull(customer.getEmail()));
            BigDecimal total = new BigDecimal(totalCents).divide(CENTS);
            legacyOrderId = linkedProduct != null
                    ? legacy.reserve(orderId, linkedProduct.longValue(), partnerId, req.quantity(), total,
                            toInstant(box.getPickupWindowStart()), toInstant(box.getPickupWindowEnd()), payMethod, buyer)
                    : legacy.reserve(orderId, req.boxId(), partnerId, req.quantity(), total,
                            toInstant(box.getPickupWindowStart()), toInstant(box.getPickupWindowEnd()), payMethod, buyer);
        } catch (LegacyBridge.StockUnavailableException e) {
            log.info("legacy stock unavailable for order {}: {}", orderId, e.getMessage());
            releaseReservation(req.boxId(), orderId, req.quantity());
            throw new ConflictException("Box stock or pickup window is no longer available");
        } catch (RuntimeException e) {
            log.error("legacy reserve failed for order {} (box {}): {}", orderId, req.boxId(), e.getMessage());
            releaseReservation(req.boxId(), orderId, req.quantity());
            throw new ConflictException("Box stock or pickup window is no longer available");
        }
        legacyLinks.insert(orderId, legacyOrderId);
        final long lid = legacyOrderId;
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            if (status == STATUS_COMMITTED) return;
                            try {
                                legacy.cancelOrphan(lid, "Заказ не создан в приложении Foodsave");
                                log.info("legacy order #{} cancelled after rollback of order {}", lid, orderId);
                            } catch (Exception ex) {
                                log.warn("legacy compensation for #{} failed, sweeper will retry: {}", lid, ex.getMessage());
                            }
                        }
                    });
        }
    }

    private void releaseReservation(UUID boxId, UUID orderId, int quantity) {
        try {
            grpc.box().withDeadlineAfter(5, TimeUnit.SECONDS)
                    .releaseBox(ReleaseBoxRequest.newBuilder()
                            .setBoxId(boxId.toString())
                            .setOrderId(orderId.toString())
                            .setQuantity(quantity)
                            .build());
        } catch (Exception e) {
            log.warn("box.releaseBox failed for order {}: {}", orderId, e.getMessage());
        }
    }

    /**
     * Бокс новой платформы купили в мини-аппе старого бэкенда: заводим заказ здесь, чтобы
     * заведение увидело бронь и код выдачи в приложении. Остаток бокса уже уменьшила
     * синхронизация, поэтому бокс не резервируем и платёж не создаём.
     */
    @Transactional
    public Order importLegacyOrder(LegacyBridge.MiniAppOrder legacyOrder, UUID boxId) {
        // GetBox отдаёт только то, что можно купить, а этот бокс уже распродан — берём служебную карточку.
        var titles = grpc.box().withDeadlineAfter(10, TimeUnit.SECONDS)
                .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder().addBoxIds(boxId.toString()).build())
                .getTitlesList();
        if (titles.isEmpty() || titles.get(0).getPartnerId().isBlank() || !titles.get(0).hasPickupWindowEnd()) {
            throw new NotFoundException("Box", boxId.toString());
        }
        var box = titles.get(0);
        UUID partnerId = UUID.fromString(box.getPartnerId());
        Instant pickupEnd = toInstant(box.getPickupWindowEnd());
        Instant pickupStart = box.hasPickupWindowStart() ? toInstant(box.getPickupWindowStart()) : pickupEnd;
        // Покупателя мини-аппа в новой платформе нет: id постоянный для одного человека,
        // чтобы его заказы не выглядели заказами разных людей.
        UUID customerId = UUID.nameUUIDFromBytes(("legacy-miniapp-user-" + legacyOrder.userId())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        legacyLinks.saveCustomer(customerId, legacyOrder.userId(),
                legacyOrder.customerName(), legacyOrder.customerPhone());
        BigDecimal total = legacyOrder.total() == null ? BigDecimal.ZERO : legacyOrder.total();
        // Комиссия — по обычной ставке заведения, чтобы заказ в приложении выглядел как любой другой.
        // Платежа в новой платформе нет: оплата на месте, расчёты по заказу ведёт старая платформа.
        CommissionResponse comm = grpc.commission().withDeadlineAfter(10, TimeUnit.SECONDS)
                .calculateCommission(CalculateRequest.newBuilder()
                        .setPartnerId(partnerId.toString())
                        .setOrderAmountCents(total.multiply(CENTS).longValue())
                        .build());
        Order order = repo.save(new Order(customerId, partnerId, boxId, legacyOrder.quantity(), total,
                new BigDecimal(comm.getPartnerAmountCents()).divide(CENTS),
                new BigDecimal(comm.getPlatformAmountCents()).divide(CENTS),
                BigDecimal.valueOf(comm.getRateApplied()), pickupStart, pickupEnd, "ru"));
        order.setPaymentMethod("CASH");
        recordStatus(order, null, "SYSTEM", "LEGACY_MINIAPP");

        // Код выдачи — номер заказа, который покупатель видит в мини-аппе.
        String code = codes.normalize(legacyOrder.orderNumber());
        if (code == null || code.length() < 4 || code.length() > 8) code = codes.generate();
        OrderStatus previous = order.getStatus();
        order.confirm(code, codes.hash(partnerId, code), pickupEnd.plus(Duration.ofMinutes(15)));
        repo.flush();
        recordStatus(order, previous, "SYSTEM", "LEGACY_MINIAPP");
        if ("READY_FOR_PICKUP".equals(legacyOrder.status())) {
            order.markReady();
            recordStatus(order, OrderStatus.CONFIRMED, "SYSTEM", "LEGACY_MINIAPP");
        }
        if (!legacyLinks.insertImported(order.getId(), legacyOrder.legacyOrderId(), legacyOrder.status())) {
            throw new ConflictException("legacy order " + legacyOrder.legacyOrderId() + " is already linked");
        }
        notifyPartnerNewOrder(order);
        publishCreated(order);
        metrics.onCreated(order);
        return order;
    }

    /**
     * Заведение изменило заказ в старом бэкенде (mini-app / старая админка) —
     * переносим это в новое приложение. Только из «живых» статусов; повтор — no-op.
     */
    @Transactional
    public Order applyLegacyStatus(UUID orderId, String legacyStatus) {
        Order o = byId(orderId);
        OrderStatus prev = o.getStatus();
        if (prev != OrderStatus.PENDING && prev != OrderStatus.CONFIRMED && prev != OrderStatus.READY) {
            return o;
        }
        switch (legacyStatus) {
            case "READY_FOR_PICKUP" -> {
                if (prev != OrderStatus.CONFIRMED) return o;
                o.markReady();
                publishStatusChanged(o, prev, "order.status.changed");
            }
            case "PICKED_UP", "COMPLETED", "DELIVERED" -> {
                if (!o.isActiveForCode()) return o;
                o.complete();
                publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_COMPLETED);
                metrics.onCompleted(o);
            }
            case "EXPIRED", "NO_SHOW" -> {
                if (prev == OrderStatus.PENDING) {
                    o.cancel(OrderStatus.EXPIRED);
                } else {
                    o.markNoShow();
                }
                releaseBox(o);
                releaseCashCommission(o);
                publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "SYSTEM", "no_show");
                metrics.onCancelled(o, "no_show");
            }
            case "CANCELLED", "CANCELLED_BY_PARTNER", "REJECTED", "CANCELLED_BY_USER" -> {
                if (prev == OrderStatus.CONFIRMED || prev == OrderStatus.READY) {
                    refundInFull(o, "Отмена заведением");
                }
                String bucket = "CANCELLED_BY_USER".equals(legacyStatus) ? "customer_request" : "other";
                o.cancelByPartner(bucket);
                releaseBox(o);
                publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "PARTNER", bucket);
                metrics.onCancelled(o, bucket);
            }
            default -> { return o; }
        }
        log.info("order {} {} -> {} from legacy status {}", orderId, prev, o.getStatus(), legacyStatus);
        return o;
    }

    private UserResponse assertBookingAllowed(UUID customerId, String locale) {
        UserResponse customer = grpc.user().withDeadlineAfter(5, TimeUnit.SECONDS)
                .getUser(GetUserRequest.newBuilder().setUserId(customerId.toString()).build());
        if (customer.getBookingAllowed()) return customer;

        Instant until = customer.hasRestrictedUntil()
                ? Instant.ofEpochSecond(customer.getRestrictedUntil().getSeconds(),
                        customer.getRestrictedUntil().getNanos())
                : null;
        throw new FoodSaveException("BOOKING_RESTRICTED", bookingRestrictionMessage(until, locale));
    }

    private static String bookingRestrictionMessage(Instant until, String locale) {
        String language = locale == null ? "ru" : locale.toLowerCase(Locale.ROOT);
        String date = until == null ? "" : DateTimeFormatter.ofPattern("d MMMM, HH:mm")
                .withLocale(language.startsWith("en") ? Locale.ENGLISH : new Locale("ru"))
                .withZone(ZoneId.of("Asia/Almaty"))
                .format(until);
        if (language.startsWith("en")) {
            return "New reservations are temporarily unavailable until " + date
                    + ". This restriction will be lifted automatically.";
        }
        if (language.startsWith("kk") || language.startsWith("kz")) {
            return "Жаңа броньдар " + date
                    + " дейін уақытша қолжетімсіз. Шектеу автоматты түрде алынады.";
        }
        return "Новые бронирования временно недоступны до " + date
                + ". Ограничение снимется автоматически.";
    }

    /** Результат создания: заказ в PENDING + ссылка, куда вести покупателя платить. */
    public record CreatedOrder(Order order, String paymentUrl) {}

    // ────────────────────────── платёжные события ──────────────────────────

    /**
     * payment.completed — деньги списаны. Только здесь заказ становится CONFIRMED,
     * генерится код выдачи и партнёр видит заказ.
     */
    @Transactional
    public void onPaymentSucceeded(UUID orderId, UUID paymentId) {
        Order o = repo.findById(orderId).orElse(null);
        if (o == null) {
            log.warn("payment.completed for unknown order {}", orderId);
            return;
        }
        if (o.getStatus() != OrderStatus.PENDING) {
            boolean closed = switch (o.getStatus()) {
                case EXPIRED, CANCELLED, CANCELLED_EARLY, CANCELLED_LATE, PARTNER_CANCELLED -> true;
                default -> false;
            };
            if (closed && paymentId != null) {
                // Оплата дошла, когда заказ уже истёк/отменён (сверка платежей досматривает их до суток,
                // а неоплаченные заказы закрываются через 15 минут): деньги списаны, заказа нет —
                // возвращаем. Повтор по уже возвращённому платежу — no-op в payment-service.
                log.warn("payment {} completed for closed order {} ({}) — refunding", paymentId, orderId, o.getStatus());
                long cents = o.getTotalAmount() == null ? 0L : o.getTotalAmount().movePointRight(2).longValueExact();
                compensatePayment(paymentId, orderId, cents);
                return;
            }
            // повторная доставка события по уже подтверждённому заказу
            log.info("payment.completed ignored: order {} is {}", orderId, o.getStatus());
            return;
        }
        if (paymentId != null) o.setPaymentId(paymentId);
        confirmInternal(o);
        notifyPartnerNewOrder(o);
        publishCreated(o);
        metrics.onCreated(o);
        log.info("order {} CONFIRMED after payment {}", orderId, paymentId);
    }

    /** payment.failed или истёк срок оплаты — снимаем бронь и отменяем заказ. */
    @Transactional
    public void onPaymentAborted(UUID orderId, String reason) {
        Order o = repo.findById(orderId).orElse(null);
        if (o == null || o.getStatus() != OrderStatus.PENDING) return;
        OrderStatus prev = o.getStatus();
        o.cancel(OrderStatus.EXPIRED);
        releaseBox(o);
        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "SYSTEM");
        metrics.onCancelled(o, reason);
        log.info("order {} EXPIRED: {}", orderId, reason);
    }

    /** Заказы, за которые не заплатили за отведённое время. Вызывается по расписанию. */
    @Transactional
    public int expireUnpaid(Duration ttl) {
        var stale = repo.findByStatusAndCreatedAtBefore(OrderStatus.PENDING, Instant.now().minus(ttl));
        for (Order o : stale) {
            onPaymentAborted(o.getId(), "payment_timeout");
        }
        return stale.size();
    }

    /**
     * Окно выдачи закрылось, а заказ так и остался CONFIRMED/READY — покупатель
     * не пришёл и не отменил. Вызывается по расписанию, не покупателем и не
     * заведением: это единственный статус, который система проставляет сама,
     * потому что ни у кого нет стимула признаться в no-show добровольно.
     */
    @Transactional
    public int markNoShows() {
        var overdue = repo.findByStatusInAndPickupWindowEndBefore(
                java.util.List.of(OrderStatus.CONFIRMED, OrderStatus.READY), Instant.now());
        for (Order o : overdue) {
            OrderStatus prev = o.getStatus();
            // Наличные — заведение ничего не получало, возвращать нечего.
            // Картой — деньги у платформы, но бокс реально пропал: это не
            // отмена, возврат тут не полагается по умолчанию.
            o.markNoShow();
            releaseBox(o);
            releaseCashCommission(o);
            publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "SYSTEM", "no_show");
            metrics.onCancelled(o, "no_show");
        }
        return overdue.size();
    }

    /**
     * Schedules transactional pickup reminders through the outbox. The narrow
     * query window is deliberately overlapped by the scheduler; notification-
     * service deduplicates each order and reminder type in Redis.
     */
    @Transactional
    public int enqueuePickupStartReminders(Duration notice) {
        Instant target = Instant.now().plus(notice);
        return enqueuePickupReminders(
                repo.findByStatusInAndPickupWindowStartBetween(activePickupStatuses(),
                        target.minus(Duration.ofMinutes(5)), target.plus(Duration.ofMinutes(5))),
                PickupReminderEvent.Type.TWO_HOURS_BEFORE_PICKUP);
    }

    @Transactional
    public int enqueuePickupCloseReminders(Duration notice) {
        Instant target = Instant.now().plus(notice);
        return enqueuePickupReminders(
                repo.findByStatusInAndPickupWindowEndBetween(activePickupStatuses(),
                        target.minus(Duration.ofMinutes(5)), target.plus(Duration.ofMinutes(5))),
                PickupReminderEvent.Type.FORTY_FIVE_MINUTES_BEFORE_CLOSE);
    }

    /** «Скоро выдача» заведению: только несобранные (CONFIRMED) заказы. */
    @Transactional
    public int enqueuePartnerPickupSoon(Duration notice) {
        Instant target = Instant.now().plus(notice);
        return enqueuePickupReminders(
                repo.findByStatusInAndPickupWindowStartBetween(java.util.List.of(OrderStatus.CONFIRMED),
                        target.minus(Duration.ofMinutes(5)), target.plus(Duration.ofMinutes(5))),
                PickupReminderEvent.Type.PARTNER_PICKUP_SOON);
    }

    private static java.util.List<OrderStatus> activePickupStatuses() {
        return java.util.List.of(OrderStatus.CONFIRMED, OrderStatus.READY);
    }

    private int enqueuePickupReminders(java.util.List<Order> orders, PickupReminderEvent.Type type) {
        for (Order order : orders) {
            Display display = displayOf(order);
            outbox.enqueue(
                    RabbitExchanges.NOTIFICATION_EVENTS,
                    RabbitExchanges.Routing.PICKUP_REMINDER,
                    new PickupReminderEvent(
                            order.getId().toString(), order.getCustomerId().toString(),
                            display.boxTitle(), display.partnerName(),
                            order.getPickupWindowStart().toString(), order.getPickupWindowEnd().toString(),
                            order.getLocale(), type,
                            order.getPartnerId() == null ? null : order.getPartnerId().toString(),
                            order.getStatus() == null ? null : order.getStatus().name()),
                    "PICKUP_REMINDER_" + type.name());
        }
        return orders.size();
    }

    private void confirmInternal(Order order) {
        OrderStatus previous = order.getStatus();
        String code;
        int attempts = 0;
        while (true) {
            code = codes.generate();
            String hash = codes.hash(order.getPartnerId(), code);
            try {
                Instant exp = order.getPickupWindowEnd().plus(Duration.ofMinutes(15));
                order.confirm(code, hash, exp);
                repo.flush();
                recordStatus(order, previous, "SYSTEM", "PAYMENT_CONFIRMED");
                break;
            } catch (RuntimeException e) {
                if (++attempts >= 5) throw new FoodSaveException("CODE_GEN_FAILED", "Cannot generate unique code");
            }
        }
    }

    /**
     * Отмена покупателем. Неоплаченный заказ отменяется сразу; за оплаченный
     * сначала возвращаем деньги и только потом отменяем — иначе человек
     * остался бы без заказа и без денег. Если провайдер возврат не принял,
     * заказ остаётся как был, а в ответе понятная причина.
     */
    @Transactional
    public Order cancel(UUID customerId, UUID orderId) {
        return cancel(customerId, orderId, null, null);
    }

    @Transactional
    public Order cancel(UUID customerId, UUID orderId, String reasonCode, String comment) {
        Order o = byId(orderId);
        if (!o.getCustomerId().equals(customerId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        if (isCancelledTerminal(o.getStatus())) {
            return o;
        }
        if (!o.canBeCancelledByCustomer(Instant.now())) {
            throw switch (o.getStatus()) {
                case COMPLETED -> new ConflictException("ORDER_ALREADY_PICKED_UP",
                        "Заказ уже выдан, отменить его нельзя");
                case READY -> new ConflictException("ORDER_ALREADY_READY",
                        "Заведение уже собрало заказ — отменить его нельзя. Если не успеваете забрать, напишите в поддержку");
                default -> new ConflictException("PICKUP_WINDOW_PASSED",
                        "Время выдачи закончилось — отменить заказ уже нельзя. Напишите в поддержку");
            };
        }
        String normalizedReason = normalizeCustomerCancelReason(reasonCode);
        String normalizedComment = normalizeCustomerCancelComment(normalizedReason, comment);
        OrderStatus prev = o.getStatus();
        if (prev == OrderStatus.CONFIRMED) {
            refundInFull(o, "Отмена покупателем");
        }
        o.cancelByCustomer(Instant.now(), normalizedReason, normalizedComment);

        releaseBox(o);
        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "CUSTOMER");
        metrics.onCancelled(o, o.getStatus() == OrderStatus.CANCELLED_EARLY ? "customer_cancel_early" : "customer_cancel_late");
        return o;
    }

    /** Все статусы, в которые заказ уходит вместо выдачи — включая устаревший CANCELLED из старых записей. */
    private static final java.util.List<OrderStatus> ALL_CANCELLED = java.util.List.of(
            OrderStatus.CANCELLED, OrderStatus.CANCELLED_EARLY, OrderStatus.CANCELLED_LATE,
            OrderStatus.EXPIRED, OrderStatus.NO_SHOW, OrderStatus.PARTNER_CANCELLED);

    /** Терминальные статусы отмены: повторный вызов cancel — не операция, а идемпотентный no-op. */
    private static boolean isCancelledTerminal(OrderStatus s) {
        return ALL_CANCELLED.contains(s);
    }

    private static java.util.List<OrderStatus> concat(OrderStatus head, java.util.List<OrderStatus> tail) {
        java.util.List<OrderStatus> out = new java.util.ArrayList<>();
        out.add(head);
        out.addAll(tail);
        return out;
    }

    /**
     * Полный возврат через payment-service. Ошибку провайдера не глотаем:
     * отменить оплаченный заказ без возврата нельзя.
     */
    private void refundInFull(Order o, String reason) {
        if (o.getPaymentId() == null) return;
        long cents = o.getTotalAmount().multiply(CENTS).longValueExact();
        try {
            var result = grpc.payment().withDeadlineAfter(20, TimeUnit.SECONDS)
                    .processRefund(kz.foodsave.proto.payment.RefundRequest.newBuilder()
                            .setPaymentId(o.getPaymentId().toString())
                            .setAmountCents(cents)
                            .setReason(reason + " · заказ " + o.getId())
                            .build());
            if (!result.getSuccess()) {
                throw new ConflictException("REFUND_FAILED",
                        "Не удалось вернуть деньги, заказ не отменён. Попробуйте позже или напишите в поддержку");
            }
        } catch (io.grpc.StatusRuntimeException e) {
            log.warn("refund for order {} failed: {}", o.getId(), e.getStatus());
            // Платёж уже возвращён раньше (повторное нажатие) — отменять можно.
            String description = e.getStatus().getDescription();
            if (description != null && description.contains("REFUNDED")) return;
            throw new ConflictException("REFUND_FAILED",
                    "Не удалось вернуть деньги, заказ не отменён. Попробуйте позже или напишите в поддержку");
        }
    }

    // ────────────────────────── партнёрская карточка ──────────────────────────

    /**
     * Детали заказа для заведения. Контакты покупателя тянем из user-service:
     * сотруднику на выдаче нужно с кем связаться, если клиент не пришёл.
     * Недоступность user-service не должна ронять карточку — тогда контактов просто нет.
     */
    @Transactional(readOnly = true)
    public OrderDtos.PartnerOrderDetailResponse partnerOrderDetail(UUID partnerId, UUID orderId) {
        return partnerOrderDetail(partnerId, orderId, true);
    }

    /**
     * @param fullContacts выдавать ли email покупателя целиком. Телефон виден всем, кто
     *                     работает с заказами заведения: сотруднику на выдаче нужно
     *                     позвонить покупателю, а не только владельцу. Email рядовому
     *                     сотруднику не нужен — его по-прежнему маскируем.
     */
    @Transactional(readOnly = true)
    public OrderDtos.PartnerOrderDetailResponse partnerOrderDetail(UUID partnerId, UUID orderId, boolean fullContacts) {
        Order o = byId(orderId);
        if (!o.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Order belongs to another partner");
        }
        OrderDtos.CustomerContact contact = null;
        try {
            var user = grpc.user().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getUser(kz.foodsave.proto.user.GetUserRequest.newBuilder()
                            .setUserId(o.getCustomerId().toString())
                            .build());
            contact = new OrderDtos.CustomerContact(
                    o.getCustomerId(),
                    emptyToNull(user.getFoodsaveId()),
                    emptyToNull(user.getPhone()),
                    fullContacts ? emptyToNull(user.getEmail()) : mask(user.getEmail()));
        } catch (Exception e) {
            var legacyCustomer = legacyLinks.customers(java.util.List.of(o.getCustomerId())).get(o.getCustomerId());
            if (legacyCustomer != null) {
                contact = new OrderDtos.CustomerContact(o.getCustomerId(), null,
                        legacyCustomer.phone(), null);
            } else {
                log.warn("user lookup failed for order {}: {}", orderId, e.getMessage());
                contact = new OrderDtos.CustomerContact(o.getCustomerId(), null, null, null);
            }
        }
        return new OrderDtos.PartnerOrderDetailResponse(
                // Сотруднику нужно видеть, что собирать: название и состав бокса.
                summaryOf(o).withBox(boxSnapshotOf(o.getBoxId())),
                contact,
                o.isActiveForCode() ? o.getOrderCode() : null,
                o.getOrderCodeExpiresAt());
    }

    /** Коды, которые покупатель обязан выбрать при отмене. */
    private static final java.util.Set<String> CUSTOMER_CANCEL_REASONS = java.util.Set.of(
            "CHANGED_MIND", "TOO_FAR", "CANT_MAKE_IT", "EXPECTED_DELIVERY",
            "WRONG_BRANCH", "WRONG_ITEM", "ACCIDENTAL", "OTHER");

    /** Причины отмены заведением. Метка метрики — только из этого списка. */
    private static final java.util.Set<String> PARTNER_CANCEL_REASONS =
            java.util.Set.of("stock_out", "sold_offline", "closing", "price_wrong", "customer_request", "other");

    /** Отмена заказа заведением (не покупателем) — например, товар закончился. */
    @Transactional
    public Order partnerCancel(UUID partnerId, UUID orderId, String reason) {
        Order o = byId(orderId);
        if (!o.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Order belongs to another partner");
        }
        if (o.getStatus() == OrderStatus.COMPLETED) {
            throw new ConflictException("Order already completed");
        }
        if (isCancelledTerminal(o.getStatus())) {
            return o;
        }
        OrderStatus prev = o.getStatus();
        if (prev == OrderStatus.CONFIRMED || prev == OrderStatus.READY) {
            // Заведение отменило оплаченный заказ — покупателю возвращаем всё.
            refundInFull(o, "Отмена заведением");
        }
        String bucket = reason == null ? "other" : reason.trim().toLowerCase(java.util.Locale.ROOT);
        if (!PARTNER_CANCEL_REASONS.contains(bucket)) bucket = "other";
        o.cancelByPartner(bucket);
        releaseBox(o);
        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "PARTNER", bucket);
        // Причина уходит меткой в Prometheus, поэтому только из фиксированного списка —
        // произвольная строка от клиента раздула бы кардинальность метрики.
        metrics.onCancelled(o, bucket);
        return o;
    }

    /** Сколько ждём покупателя после начала окна, прежде чем заведению можно закрыть заказ. */
    public static final java.time.Duration NO_SHOW_GRACE = java.time.Duration.ofMinutes(30);

    /**
     * Заведение отмечает, что покупатель не пришёл. Раньше NO_SHOW ставила только
     * система после конца окна, и бокс до вечера висел «занятым». Теперь через
     * {@link #NO_SHOW_GRACE} после начала окна заведение может закрыть заказ само:
     * бокс возвращается в продажу. Денег не возвращаем — как и при системном no-show.
     */
    @Transactional
    public Order partnerNoShow(UUID partnerId, UUID orderId) {
        Order o = byId(orderId);
        if (!o.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Order belongs to another partner");
        }
        if (o.getStatus() == OrderStatus.NO_SHOW) return o;
        if (o.getStatus() != OrderStatus.CONFIRMED && o.getStatus() != OrderStatus.READY) {
            throw new ConflictException("Отметить «не забрал» можно только у оплаченного или собранного заказа");
        }
        if (o.getPickupWindowStart() == null) {
            throw new ConflictException("У заказа нет окна выдачи — его закроет система");
        }
        if (Instant.now().isBefore(o.getPickupWindowStart().plus(NO_SHOW_GRACE))) {
            throw new ConflictException("Покупатель ещё может прийти: отметить можно через 30 минут после начала выдачи");
        }
        OrderStatus prev = o.getStatus();
        o.markNoShow();
        // Бокс снова в продажу только у наличного заказа: за оплаченный картой
        // заведение получит деньги, и повторная продажа того же бокса была бы
        // двойной выручкой за одну еду.
        if ("CASH".equalsIgnoreCase(o.getPaymentMethod())) {
            releaseBox(o);
            // Комиссию здесь НЕ снимаем: при оплате наличными заведение могло взять деньги и
            // отметить «не пришёл» — долг перед FoodSave исчез бы. Снимает её только системное
            // истечение окна выдачи (markNoShows / событие EXPIRED); спорные случаи — через админку.
        }
        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "PARTNER", "no_show");
        ws.convertAndSend("/topic/partner/" + partnerId + "/orders", OrderDtos.OrderResponse.from(o));
        metrics.onCancelled(o, "no_show");
        return o;
    }

    private static String normalizeCustomerCancelReason(String reasonCode) {
        if (reasonCode == null || reasonCode.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Cancellation reason is required");
        }
        String normalized = reasonCode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!CUSTOMER_CANCEL_REASONS.contains(normalized)) {
            throw new FoodSaveException("BAD_REQUEST", "Unsupported cancellation reason");
        }
        return normalized;
    }

    private static String normalizeCustomerCancelComment(String reasonCode, String comment) {
        String normalized = comment == null ? null : comment.trim();
        if ("OTHER".equals(reasonCode) && (normalized == null || normalized.length() < 15)) {
            throw new FoodSaveException("BAD_REQUEST", "Comment is required for OTHER cancellation reason");
        }
        if (normalized != null && normalized.length() > 500) {
            throw new FoodSaveException("BAD_REQUEST", "Cancellation comment is too long");
        }
        return normalized == null || normalized.isEmpty() ? null : normalized;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** Оставляем последние 4 символа — узнать «свой» контакт можно, выгрузить базу нельзя. */
    private static String mask(String value) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        return trimmed.length() <= 4 ? "***" : "***" + trimmed.substring(trimmed.length() - 4);
    }


    /**
     * Почему по заказу нельзя показать код выдачи — человеческим языком и с
     * отдельным кодом ошибки на каждый случай.
     *
     * <p>Раньше отвечали общим {@code CONFLICT} с текстом «Code not available in
     * status PENDING»: приложение не могло отличить «ещё не оплачен» от любой
     * другой ошибки и показывало «не удалось выполнить запрос».</p>
     */
    private static ConflictException codeUnavailable(Order o) {
        // Статус остаётся 409 — приложение уже на него реагирует; меняется
        // только код и текст, чтобы было что показать человеку.
        return switch (o.getStatus()) {
            case PENDING -> new ConflictException("ORDER_NOT_PAID",
                    "Код выдачи появится после оплаты заказа");
            case COMPLETED -> new ConflictException("ORDER_ALREADY_PICKED_UP",
                    "Заказ уже выдан — повторно по этому коду ничего не выдать");
            case CANCELLED -> new ConflictException("ORDER_CANCELLED",
                    "Заказ отменён, код выдачи недоступен");
            default -> new ConflictException("CODE_UNAVAILABLE",
                    "Код выдачи сейчас недоступен");
        };
    }

    @Transactional(readOnly = true)
    public OrderDtos.CodeResponse getCode(UUID customerId, UUID orderId) {
        Order o = byId(orderId);
        if (!o.getCustomerId().equals(customerId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        if (isPickedUpWithCode(o)) {
            return new OrderDtos.CodeResponse(o.getOrderCode(), o.getOrderCodeExpiresAt(),
                    o.getStatus(), true, o.getCompletedAt());
        }
        if (!o.isActiveForCode()) {
            throw codeUnavailable(o);
        }
        return new OrderDtos.CodeResponse(o.getOrderCode(), o.getOrderCodeExpiresAt(),
                o.getStatus(), false, null);
    }

    /** Выданный заказ: код остался, но уже погашен. */
    private static boolean isPickedUpWithCode(Order o) {
        return o.getStatus() == OrderStatus.COMPLETED && o.getOrderCode() != null;
    }

    // ────────────────────────── QR-самовывоз ──────────────────────────

    /** Покупатель получает подписанный QR-токен (основной способ выдачи). */
    @Transactional(readOnly = true)
    public OrderDtos.PickupTokenResponse getPickupToken(UUID customerId, UUID orderId) {
        Order o = byId(orderId);
        if (!o.getCustomerId().equals(customerId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        if (!o.isActiveForCode() && !isPickedUpWithCode(o)) {
            throw codeUnavailable(o);
        }
        // У выданного заказа QR тот же — показать можно, выдать по нему нельзя:
        // скан проверяет статус и ответит «уже выдан».
        PickupTokenService.Issued t = pickupTokens.issue(o);
        boolean used = o.getStatus() == OrderStatus.COMPLETED;
        return new OrderDtos.PickupTokenResponse(t.token(), t.expiresAt(),
                o.getStatus(), used, used ? o.getCompletedAt() : null);
    }

    /**
     * Сотрудник заведения сканирует QR. Проверка подписи/срока/версии/принадлежности.
     * Состояние НЕ меняем — сначала показываем заказ, выдачу подтверждает confirmPickup.
     */
    @Transactional(readOnly = true)
    public OrderDtos.PickupOrderResponse scanPickup(UUID staffPartnerId, String token) {
        if (rateLimiter.isBlocked(staffPartnerId)) {
            throw new FoodSaveException("RATE_LIMITED", "Too many scans, try again later");
        }
        PickupTokenService.Parsed p;
        try {
            p = pickupTokens.verify(token);
        } catch (FoodSaveException e) {
            rateLimiter.recordFail(staffPartnerId);
            throw e;
        }
        if (!p.partnerId().equals(staffPartnerId)) {
            rateLimiter.recordFail(staffPartnerId);
            throw new FoodSaveException("FORBIDDEN", "Order belongs to another partner");
        }
        Order o = byId(p.orderId());
        if (!o.getPartnerId().equals(staffPartnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Order belongs to another partner");
        }
        if (p.version() != o.getPickupTokenVersion()) {
            rateLimiter.recordFail(staffPartnerId);
            throw new FoodSaveException("PICKUP_TOKEN_REVOKED", "QR is no longer valid, ask customer to refresh");
        }
        if (!o.isActiveForCode()) {
            throw codeUnavailable(o);
        }
        rateLimiter.resetOnSuccess(staffPartnerId);
        return pickupView(o);
    }

    /** Fallback: сотрудник вводит 6-значный order_code вручную (камера/QR недоступны). */
    @Transactional(readOnly = true)
    public OrderDtos.PickupOrderResponse scanPickupByCode(UUID staffPartnerId, String rawCode) {
        if (rateLimiter.isBlocked(staffPartnerId)) {
            throw new FoodSaveException("RATE_LIMITED", "Too many attempts, try again later");
        }
        String code = codes.normalize(rawCode);
        if (code == null || code.length() < 4) {
            rateLimiter.recordFail(staffPartnerId);
            throw new FoodSaveException("INVALID_CODE", "Invalid code format");
        }
        String hash = codes.hash(staffPartnerId, code);
        Order o = repo.findActiveByPartnerAndCodeHash(staffPartnerId, hash)
                .orElseGet(() -> { rateLimiter.recordFail(staffPartnerId); return null; });
        if (o == null) {
            throw new FoodSaveException("CODE_NOT_FOUND", "Code not found");
        }
        if (o.getOrderCodeExpiresAt() != null && Instant.now().isAfter(o.getOrderCodeExpiresAt())) {
            rateLimiter.recordFail(staffPartnerId);
            throw new ConflictException("Code expired");
        }
        rateLimiter.resetOnSuccess(staffPartnerId);
        return pickupView(o);
    }

    private OrderDtos.PickupOrderResponse pickupView(Order o) {
        var user = customersOf(java.util.List.of(o)).get(o.getCustomerId());
        String name = user == null ? null : fullName(user.getFirstName(), user.getLastName());
        return OrderDtos.PickupOrderResponse.of(o, boxSnapshotOf(o.getBoxId()), name);
    }

    /** Сотрудник жмёт «Подтвердить выдачу» → заказ COMPLETED (выдан). */
    @Transactional
    public Order confirmPickup(UUID staffPartnerId, UUID orderId) {
        Order o = byId(orderId);
        if (!o.getPartnerId().equals(staffPartnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        if (o.getStatus() == OrderStatus.COMPLETED) {
            return o; // идемпотентно — повторное подтверждение безопасно
        }
        if (!o.isActiveForCode()) {
            throw new ConflictException("Order not pickable in status " + o.getStatus());
        }
        OrderStatus prev = o.getStatus();
        o.complete();
        rateLimiter.resetOnSuccess(staffPartnerId);
        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_COMPLETED);
        metrics.onCompleted(o);
        ws.convertAndSend("/topic/partner/" + staffPartnerId + "/orders",
                OrderDtos.OrderResponse.from(o));
        return o;
    }

    /**
     * Выдача заказа администратором платформы.
     *
     * Кассир подтверждает выдачу сканом, но заведение иногда забывает нажать
     * кнопку, а покупатель бокс забрал. Тогда заказ висит собранным и портит
     * отчётность: поддержка должна уметь закрыть его вручную. В отличие от
     * {@link #confirmPickup}, не проверяет владение заведением — админ
     * действует поверх всех партнёров.
     */
    @Transactional
    public Order completeByAdmin(UUID orderId) {
        return completeByAdmin(orderId, null, null);
    }

    /** Причины ручной выдачи, которые понимает админка. */
    static final java.util.Set<String> ADMIN_COMPLETE_REASONS =
            java.util.Set.of("SCANNER_FAILED", "CODE_DICTATED", "OTHER");

    /**
     * Ручная выдача с причиной: «сканер не сработал», «код продиктовали», «другое».
     * Код причины уходит в order_status_history (ADMIN_&lt;код&gt;, actor ADMIN),
     * код и текст — в orders.audit_log. Без причины (старые клиенты) — код MANUAL.
     */
    @Transactional
    public Order completeByAdmin(UUID orderId, String reasonCode, String reason) {
        String code = normalizeAdminCompleteReason(reasonCode, reason);
        String comment = reason == null || reason.isBlank() ? null : reason.trim();
        Order o = byId(orderId);
        if (o.getStatus() == OrderStatus.COMPLETED) {
            return o; // идемпотентно
        }
        if (!o.isActiveForCode()) {
            throw new ConflictException("Order not pickable in status " + o.getStatus());
        }
        OrderStatus prev = o.getStatus();
        o.complete();
        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_COMPLETED, null, null,
                "ADMIN_" + code, "ADMIN");
        metrics.onCompleted(o);
        ws.convertAndSend("/topic/partner/" + o.getPartnerId() + "/orders",
                OrderDtos.OrderResponse.from(o));
        auditAdmin("ORDER_ADMIN_COMPLETE", o, prev, code, comment);
        log.info("order {} completed by admin ({}): {} -> {}", orderId, code, prev, o.getStatus());
        return o;
    }

    static String normalizeAdminCompleteReason(String reasonCode, String reason) {
        if (reasonCode == null || reasonCode.isBlank()) return "MANUAL";
        String code = reasonCode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!ADMIN_COMPLETE_REASONS.contains(code)) {
            throw new FoodSaveException("BAD_REQUEST", "Unknown manual pickup reason: " + reasonCode);
        }
        if ("OTHER".equals(code) && (reason == null || reason.isBlank())) {
            throw new FoodSaveException("BAD_REQUEST", "Describe the reason for manual pickup");
        }
        if (reason != null && reason.trim().length() > 500) {
            throw new FoodSaveException("BAD_REQUEST", "Reason is too long");
        }
        return code;
    }

    /**
     * Отмена заказа администратором платформы (поддержка разбирает спор, заведение
     * не может выдать заказ и т.п.).
     *
     * Идёт тем же путём, что и отмена заведением ({@link #partnerCancel}): оплаченный
     * онлайн (CONFIRMED/READY) заказ сначала возвращается целиком через payment-service —
     * если провайдер возврат не принял, заказ остаётся как был и админ получает
     * REFUND_FAILED; затем бронь бокса снимается, в outbox уходит order.cancelled
     * (покупатель и заведение получают пуш, аналитика и старый бэкенд — статус).
     * Покупателя не штрафуем: статус PARTNER_CANCELLED, кто отменил — по коду причины
     * ADMIN_CANCELLED, actor_type=ADMIN в истории и cancelledBy=ADMIN в событии.
     * Неоплаченный PENDING отменяется без возврата; если оплата всё же дойдёт позже,
     * {@link #onPaymentSucceeded} вернёт её как по любому закрытому заказу.
     */
    @Transactional
    public Order cancelByAdmin(UUID orderId, String reason) {
        Order o = byId(orderId);
        if (isCancelledTerminal(o.getStatus())) {
            return o; // идемпотентно
        }
        if (o.getStatus() == OrderStatus.COMPLETED) {
            throw new ConflictException("ORDER_ALREADY_PICKED_UP", "Заказ уже выдан, отменить его нельзя");
        }
        String comment = reason == null ? null : reason.trim();
        if (comment == null || comment.isEmpty()) {
            throw new FoodSaveException("BAD_REQUEST", "Cancellation reason is required");
        }
        if (comment.length() > 500) {
            throw new FoodSaveException("BAD_REQUEST", "Cancellation reason is too long");
        }
        OrderStatus prev = o.getStatus();
        if (prev == OrderStatus.CONFIRMED || prev == OrderStatus.READY) {
            refundInFull(o, "Отмена администратором");
        }
        o.cancelByAdmin(comment);
        releaseBox(o);
        // Внутренний комментарий админа покупателю не показываем: в событии причины нет,
        // в историю пишем код ADMIN_CANCELLED.
        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "ADMIN", null, Order.ADMIN_CANCEL_REASON);
        ws.convertAndSend("/topic/partner/" + o.getPartnerId() + "/orders", OrderDtos.OrderResponse.from(o));
        metrics.onCancelled(o, "admin_cancel");
        auditAdmin("ORDER_ADMIN_CANCEL", o, prev, Order.ADMIN_CANCEL_REASON, comment);
        log.info("order {} cancelled by admin: {} -> {}", orderId, prev, o.getStatus());
        return o;
    }

    /**
     * Смена статуса администратором с обязательной причиной. Кто и почему — в orders.audit_log
     * (ORDER_ADMIN_STATUS: роль, пользователь, причина), в истории статусов actor ADMIN.
     * <ul>
     *   <li>READY — из CONFIRMED (заведение собрало, но не отметило);</li>
     *   <li>NO_SHOW — из CONFIRMED/READY: бронь бокса снимается, комиссия по наличному заказу тоже;</li>
     *   <li>COMPLETED — из CONFIRMED/READY (как ручная выдача) и из NO_SHOW: система закрыла заказ
     *       как невыданный, а его забрали — наличный платёж восстанавливается вместе с комиссией;</li>
     *   <li>отмена — отдельным {@link #cancelByAdmin}.</li>
     * </ul>
     */
    @Transactional
    public Order changeStatusByAdmin(UUID orderId, String target, String reason) {
        String comment = reason == null ? "" : reason.trim();
        if (comment.isEmpty()) throw new FoodSaveException("BAD_REQUEST", "Укажите причину смены статуса");
        if (comment.length() > 500) throw new FoodSaveException("BAD_REQUEST", "Причина длиннее 500 символов");
        OrderStatus to;
        try {
            to = OrderStatus.valueOf(target == null ? "" : target.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("BAD_REQUEST", "Неизвестный статус: " + target);
        }
        Order o = byId(orderId);
        OrderStatus prev = o.getStatus();
        if (prev == to) return o;
        switch (to) {
            case READY -> {
                if (prev != OrderStatus.CONFIRMED) throw notAllowed(prev, to);
                o.markReady();
                publishStatusChanged(o, prev, "order.status.changed", null, null, "ADMIN_STATUS", "ADMIN");
            }
            case NO_SHOW -> {
                if (!o.isActiveForCode()) throw notAllowed(prev, to);
                o.markNoShow();
                releaseBox(o);
                releaseCashCommission(o);
                publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_CANCELLED, "ADMIN", null, "ADMIN_NO_SHOW", "ADMIN");
                metrics.onCancelled(o, "no_show");
            }
            case COMPLETED -> {
                if (o.isActiveForCode()) {
                    o.complete();
                } else if (prev == OrderStatus.NO_SHOW) {
                    if (o.isCash() && o.getPaymentId() != null) reinstateCashPayment(o, comment);
                    o.complete();
                } else {
                    throw notAllowed(prev, to);
                }
                publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_COMPLETED, null, null, "ADMIN_STATUS", "ADMIN");
                metrics.onCompleted(o);
            }
            default -> throw notAllowed(prev, to);
        }
        ws.convertAndSend("/topic/partner/" + o.getPartnerId() + "/orders", OrderDtos.OrderResponse.from(o));
        auditAdmin("ORDER_ADMIN_STATUS", o, prev, "ADMIN_STATUS", comment);
        log.info("order {} status changed by admin: {} -> {}", orderId, prev, o.getStatus());
        return o;
    }

    private static ConflictException notAllowed(OrderStatus from, OrderStatus to) {
        return new ConflictException("STATUS_CHANGE_NOT_ALLOWED", "Нельзя перевести заказ из " + from + " в " + to);
    }

    /** Восстановить наличный платёж и комиссию, иначе выданный заказ остался бы без комиссии. */
    private void reinstateCashPayment(Order o, String reason) {
        try {
            grpc.payment().withDeadlineAfter(10, TimeUnit.SECONDS)
                    .reinstateCashPayment(kz.foodsave.proto.payment.ReinstateRequest.newBuilder()
                            .setPaymentId(o.getPaymentId().toString())
                            .setReason("Выдан после «не пришёл» · заказ " + o.getId() + " · " + reason)
                            .build());
        } catch (io.grpc.StatusRuntimeException e) {
            log.warn("reinstate payment for order {} failed: {}", o.getId(), e.getStatus());
            throw new ConflictException("REINSTATE_FAILED", "Не удалось вернуть комиссию по заказу — статус не изменён. Попробуйте ещё раз");
        }
    }

    private void auditAdmin(String action, Order o, OrderStatus before, String reasonCode, String reason) {
        try {
            UUID actor = kz.foodsave.shared.security.SecurityUtils.currentKeycloakId()
                    .map(UUID::fromString).orElse(null);
            String role = kz.foodsave.shared.security.SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN"
                    : kz.foodsave.shared.security.SecurityUtils.hasRole("ADMIN") ? "ADMIN"
                    : kz.foodsave.shared.security.SecurityUtils.hasRole("SUPPORT_MANAGER") ? "SUPPORT_MANAGER"
                    : "ADMIN";
            auditLog.save(new kz.foodsave.shared.domain.audit.AuditLog(
                    actor, role, action, "Order", o.getId(),
                    "{\"status\":\"" + before + "\"}",
                    "{\"status\":\"" + o.getStatus() + "\",\"reasonCode\":\"" + jsonEscape(reasonCode)
                            + "\",\"reason\":\"" + jsonEscape(reason) + "\"}",
                    null, null, true));
        } catch (RuntimeException e) {
            log.warn("audit {} for order {} not saved: {}", action, o.getId(), e.getMessage());
        }
    }

    static String jsonEscape(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.toString();
    }

    @Transactional
    public OrderDtos.ValidateResponse validateCode(UUID partnerId, String rawCode) {
        if (rateLimiter.isBlocked(partnerId)) {
            return new OrderDtos.ValidateResponse(false, null, null,
                    "Too many failed attempts, try again later");
        }
        String code = codes.normalize(rawCode);
        if (code == null || code.length() < 4) {
            rateLimiter.recordFail(partnerId);
            metrics.onValidationFailed("invalid_format");
            return new OrderDtos.ValidateResponse(false, null, null, "Invalid code format");
        }
        String hash = codes.hash(partnerId, code);
        Order o = repo.findActiveByPartnerAndCodeHash(partnerId, hash).orElse(null);
        if (o == null) {
            rateLimiter.recordFail(partnerId);
            metrics.onValidationFailed("not_found");
            return new OrderDtos.ValidateResponse(false, null, null, "Code not found");
        }
        if (o.getOrderCodeExpiresAt() != null && Instant.now().isAfter(o.getOrderCodeExpiresAt())) {
            rateLimiter.recordFail(partnerId);
            metrics.onValidationFailed("expired");
            return new OrderDtos.ValidateResponse(false, o.getId(), o.getStatus(), "Code expired");
        }
        OrderStatus prev = o.getStatus();
        o.complete();
        rateLimiter.resetOnSuccess(partnerId);

        publishStatusChanged(o, prev, RabbitExchanges.Routing.ORDER_COMPLETED);
        metrics.onCompleted(o);
        ws.convertAndSend("/topic/partner/" + partnerId + "/orders",
                OrderDtos.OrderResponse.from(o));
        return new OrderDtos.ValidateResponse(true, o.getId(), o.getStatus(), null);
    }

    @Transactional
    public Order markReady(UUID partnerId, UUID orderId) {
        Order o = byId(orderId);
        if (!o.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        if (o.getStatus() != OrderStatus.CONFIRMED) {
            throw new ConflictException("Order is not in CONFIRMED state");
        }
        OrderStatus prev = o.getStatus();
        o.markReady();
        publishStatusChanged(o, prev, "order.status.changed");
        ws.convertAndSend("/topic/partner/" + partnerId + "/orders",
                OrderDtos.OrderResponse.from(o));
        return o;
    }

    @Transactional(readOnly = true)
    public Order byId(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("Order", id.toString()));
    }

    public void markReviewed(UUID orderId) {
        Order o = byId(orderId);
        if (!o.isReviewed()) {
            o.markReviewed();
            repo.save(o);
        }
    }

    @Transactional(readOnly = true)
    public Page<Order> myOrders(UUID customerId, Pageable pageable) {
        return repo.findByCustomerId(customerId, pageable);
    }

    /**
     * /orders/my с фильтром по статус-группе.
     * ACTIVE = (PENDING, CONFIRMED, READY);
     * COMPLETED / HISTORY / PAST = (COMPLETED, CANCELLED) — чтобы в истории показывались и завершенные, и отмененные;
     * COMPLETED_ONLY = (COMPLETED);
     * CANCELLED = (CANCELLED);
     * либо перечисление статусов через запятую (например, COMPLETED,CANCELLED).
     */
    @Transactional(readOnly = true)
    public Page<Order> myOrders(UUID customerId, String statusGroup, Pageable pageable) {
        if (statusGroup == null || statusGroup.isBlank() || "ALL".equalsIgnoreCase(statusGroup.trim())) {
            return repo.findByCustomerId(customerId, pageable);
        }
        String group = statusGroup.toUpperCase().trim();
        java.util.List<OrderStatus> statuses = switch (group) {
            case "ACTIVE" -> java.util.List.of(OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.READY);
            case "COMPLETED", "HISTORY", "PAST" -> concat(OrderStatus.COMPLETED, ALL_CANCELLED);
            case "COMPLETED_ONLY" -> java.util.List.of(OrderStatus.COMPLETED);
            case "CANCELLED" -> ALL_CANCELLED;
            default -> {
                String[] parts = group.split(",");
                java.util.List<OrderStatus> parsed = new java.util.ArrayList<>();
                for (String part : parts) {
                    String p = part.trim();
                    if ("ACTIVE".equalsIgnoreCase(p)) {
                        parsed.addAll(java.util.List.of(OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.READY));
                    } else if ("COMPLETED".equalsIgnoreCase(p) || "HISTORY".equalsIgnoreCase(p) || "PAST".equalsIgnoreCase(p)) {
                        parsed.addAll(concat(OrderStatus.COMPLETED, ALL_CANCELLED));
                    } else {
                        try {
                            parsed.add(OrderStatus.valueOf(p));
                        } catch (IllegalArgumentException ignored) {}
                    }
                }
                if (!parsed.isEmpty()) {
                    yield parsed.stream().distinct().toList();
                }
                throw new FoodSaveException("BAD_REQUEST",
                        "status must be ACTIVE|COMPLETED|CANCELLED|HISTORY");
            }
        };
        return repo.findByCustomerIdAndStatusIn(customerId, statuses, pageable);
    }

    /**
     * Мои заказы с подписями: название и фото бокса, имя заведения. Без них
     * список заказов в приложении был набором сумм без картинок. Соседние
     * сервисы опрашиваются одним батчем на страницу.
     */
    @Transactional(readOnly = true)
    public Page<OrderDtos.OrderResponse> myOrderRows(UUID customerId, String statusGroup, Pageable pageable) {
        Page<Order> page = myOrders(customerId, statusGroup, pageable);
        java.util.Map<UUID, kz.foodsave.proto.box.BoxTitle> boxes = boxSnapshotsOf(page.getContent());
        java.util.Map<UUID, String> partners = partnerNamesOf(page.getContent());
        return page.map(o -> {
            var box = boxes.get(o.getBoxId());
            return OrderDtos.OrderResponse.from(o, null,
                    box == null ? null : emptyToNull(box.getTitle()),
                    box == null ? null : emptyToNull(box.getImageUrl()),
                    partners.get(o.getPartnerId()));
        });
    }

    /**
     * Строки общего списка для команды FoodSave. В самом Order намеренно нет
     * денормализованных названий и картинок, поэтому собираем их одним батчем
     * на страницу. Иначе админка показывала UUID, «картой» для наличного
     * заказа и пустое место вместо фото.
     */
    @Transactional(readOnly = true)
    public Page<OrderDtos.OrderResponse> adminOrderRows(OrderStatus status, UUID partnerId,
                                                         UUID customerId, Instant from, Instant to,
                                                         Pageable pageable) {
        return adminOrderRows(status == null ? java.util.List.of() : java.util.List.of(status),
                partnerId, customerId, from, to, null, pageable, null);
    }

    /** Заглушка для IN: пустой список в JPQL ломает запрос, а этого id ни у кого нет. */
    private static final java.util.List<UUID> NO_IDS = java.util.List.of(new UUID(0L, 0L));

    /** Поля, по которым админка может сортировать список заказов. */
    static final java.util.Set<String> ADMIN_SORTABLE = java.util.Set.of("createdAt", "totalAmount");

    /**
     * @param statuses  пусто — любые статусы; иначе заказ в одном из них
     * @param q         префикс id / номера заказа, либо часть названия заведения или бокса
     * @param direction asc|desc; не задан — берём направление из sort, без sort — createdAt desc
     */
    @Transactional(readOnly = true)
    public Page<OrderDtos.OrderResponse> adminOrderRows(java.util.Collection<OrderStatus> statuses,
                                                         UUID partnerId, UUID customerId,
                                                         Instant from, Instant to, String q,
                                                         Pageable pageable, String direction) {
        boolean anyStatus = statuses == null || statuses.isEmpty();
        String needle = q == null ? "" : q.trim();
        boolean noQuery = needle.isEmpty();
        String idPrefix = noQuery ? "" : idPrefixPattern(needle);
        java.util.Collection<UUID> qPartners = NO_IDS;
        java.util.Collection<UUID> qBoxes = NO_IDS;
        // По одной букве названия искать бессмысленно — тут только номер заказа.
        if (needle.length() >= 2) {
            AdminOrderLabels.Matches m = adminLabels.find(needle);
            if (!m.partnerIds().isEmpty()) qPartners = m.partnerIds();
            if (!m.boxIds().isEmpty()) qBoxes = m.boxIds();
        }
        Page<Order> page = repo.adminSearch(anyStatus, anyStatus ? java.util.List.of(OrderStatus.PENDING) : statuses,
                partnerId, customerId, from, to,
                noQuery, idPrefix, qPartners, qBoxes,
                adminPage(pageable, direction));
        java.util.Map<UUID, kz.foodsave.proto.box.BoxTitle> boxes = boxSnapshotsOf(page.getContent());
        java.util.Map<UUID, String> partners = partnerNamesOf(page.getContent());
        return page.map(o -> {
            var box = boxes.get(o.getBoxId());
            return OrderDtos.OrderResponse.from(o, null,
                    box == null ? null : emptyToNull(box.getTitle()),
                    box == null ? null : emptyToNull(box.getImageUrl()),
                    partners.get(o.getPartnerId()));
        });
    }

    /**
     * LIKE-шаблон для поиска по id: номер заказа — это первые 8 символов id в
     * верхнем регистре, а id в базе в нижнем. «#1C8F» и «1c8f8746-…» найдут одно.
     * Всё, что не может быть частью UUID, превращает шаблон в заведомо пустой.
     */
    static String idPrefixPattern(String q) {
        String p = q.trim();
        if (p.startsWith("#")) p = p.substring(1);
        p = p.toLowerCase(Locale.ROOT);
        if (p.isEmpty() || !p.matches("[0-9a-f-]{1,36}")) return "~";
        return p + "%";
    }

    /** Разбор status=A,B,C (или status=A&status=B) для списка заказов в админке. */
    public static java.util.List<OrderStatus> parseStatuses(java.util.Collection<String> raw) {
        if (raw == null) return java.util.List.of();
        java.util.LinkedHashSet<OrderStatus> out = new java.util.LinkedHashSet<>();
        for (String chunk : raw) {
            if (chunk == null) continue;
            for (String part : chunk.split(",")) {
                String v = part.trim().toUpperCase(Locale.ROOT);
                if (v.isEmpty()) continue;
                try {
                    out.add(OrderStatus.valueOf(v));
                } catch (IllegalArgumentException e) {
                    throw new FoodSaveException("BAD_REQUEST", "Unknown order status: " + part.trim());
                }
            }
        }
        return java.util.List.copyOf(out);
    }

    /**
     * Сортировка списка заказов в админке: только createdAt / totalAmount,
     * остальное (и мусор вроде sort=foo) — createdAt. id вторым ключом, чтобы
     * страницы не перемешивались при одинаковых суммах.
     */
    static Pageable adminPage(Pageable pageable, String direction) {
        org.springframework.data.domain.Sort.Order requested = pageable.getSort().stream().findFirst().orElse(null);
        String property = requested != null && ADMIN_SORTABLE.contains(requested.getProperty())
                ? requested.getProperty() : "createdAt";
        org.springframework.data.domain.Sort.Direction dir;
        if (direction != null && !direction.isBlank()) {
            dir = org.springframework.data.domain.Sort.Direction.fromOptionalString(direction.trim())
                    .orElseThrow(() -> new FoodSaveException("BAD_REQUEST", "direction must be asc|desc"));
        } else if (requested != null && ADMIN_SORTABLE.contains(requested.getProperty())) {
            dir = requested.getDirection();
        } else {
            dir = org.springframework.data.domain.Sort.Direction.DESC;
        }
        org.springframework.data.domain.Sort sort = org.springframework.data.domain.Sort.by(dir, property)
                .and(org.springframework.data.domain.Sort.by(dir, "id"));
        if (pageable.isUnpaged()) {
            return org.springframework.data.domain.PageRequest.of(0, 50, sort);
        }
        return org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
    }

    private java.util.Map<UUID, kz.foodsave.proto.box.BoxTitle> boxSnapshotsOf(java.util.List<Order> orders) {
        java.util.List<String> ids = orders.stream().map(o -> o.getBoxId().toString()).distinct().toList();
        if (ids.isEmpty()) return java.util.Map.of();
        try {
            var response = grpc.box().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder().addAllBoxIds(ids).build());
            java.util.Map<UUID, kz.foodsave.proto.box.BoxTitle> out = new java.util.HashMap<>();
            for (var t : response.getTitlesList()) out.put(UUID.fromString(t.getBoxId()), t);
            return out;
        } catch (Exception e) {
            log.warn("cannot resolve boxes for order list: {}", e.getMessage());
            return java.util.Map.of();
        }
    }

    private java.util.Map<UUID, String> partnerNamesOf(java.util.List<Order> orders) {
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        for (UUID partnerId : orders.stream().map(Order::getPartnerId).distinct().toList()) {
            try {
                PartnerResponse p = grpc.partner().withDeadlineAfter(2, TimeUnit.SECONDS)
                        .getPartner(GetPartnerRequest.newBuilder().setId(partnerId.toString()).build());
                if (!p.getName().isBlank()) out.put(partnerId, p.getName());
            } catch (Exception e) {
                log.warn("cannot resolve partner {} for order list: {}", partnerId, e.getMessage());
            }
        }
        return out;
    }

    /**
     * Та же карточка заказа, но для поддержки: владельца не проверяем — спор
     * разбирают со стороны, а не из аккаунта покупателя.
     */
    @Transactional(readOnly = true)
    public OrderDtos.AdminOrderDetail adminSummary(UUID orderId) {
        Order o = byId(orderId);
        var summary = summaryOf(o).withBox(boxSnapshotOf(o.getBoxId()));
        String partnerName = partnerNamesOf(java.util.List.of(o)).get(o.getPartnerId());
        // Поддержке код нужен всегда: спор «я забрал / не забрал» разбирают
        // по нему и после выдачи, поэтому маска покупателя здесь не нужна.
        return new OrderDtos.AdminOrderDetail(summary, o.getCustomerId(), o.getPaymentMethod(),
                o.getOrderCode(), o.getId().toString().substring(0, 8).toUpperCase(), partnerName,
                o.getCancellationReasonCode(), o.getCancellationComment());
    }

    /** Минимум заказов за период, чтобы доля неявок что-то значила. */
    public static final int NO_SHOW_MIN_ORDERS = 5;

    /**
     * Отчёт «Неявки»: по каждому заведению с заказами за последние days дней —
     * сколько заказов, сколько no-show и поздних отмен, когда была последняя неявка.
     * Заведения с числом заказов меньше minOrders отбрасываем: 1 из 2 — это не 50%.
     * Сортировка — по доле неявок, при равенстве — по числу неявок.
     */
    @Transactional(readOnly = true)
    public java.util.List<OrderDtos.NoShowPartnerRow> noShowReport(int days, int minOrders) {
        if (days < 1 || days > 365) {
            throw new FoodSaveException("BAD_REQUEST", "days must be between 1 and 365");
        }
        int min = Math.max(1, minOrders);
        Instant since = Instant.now().minus(Duration.ofDays(days));
        java.util.List<Object[]> raw = repo.noShowStats(since, min);
        java.util.Map<UUID, String> names = adminLabels.partnerNames(
                raw.stream().map(r -> (UUID) r[0]).toList());
        return noShowRows(raw, names);
    }

    static java.util.List<OrderDtos.NoShowPartnerRow> noShowRows(java.util.List<Object[]> raw,
                                                                 java.util.Map<UUID, String> names) {
        return raw.stream()
                .map(r -> {
                    UUID partnerId = (UUID) r[0];
                    long orders = toLong(r[1]);
                    long noShows = toLong(r[2]);
                    double rate = orders == 0 ? 0d : (double) noShows / orders;
                    return new OrderDtos.NoShowPartnerRow(partnerId, names.get(partnerId), orders, noShows,
                            rate, toLong(r[3]), anyInstant(r[4]));
                })
                .sorted(java.util.Comparator
                        .comparingDouble(OrderDtos.NoShowPartnerRow::noShowRate).reversed()
                        .thenComparing(java.util.Comparator.comparingLong(OrderDtos.NoShowPartnerRow::noShows).reversed())
                        .thenComparing(java.util.Comparator.comparingLong(OrderDtos.NoShowPartnerRow::orders).reversed()))
                .toList();
    }

    /**
     * Журнал изменений заказа для карточки в админке: кто (по возможности с именем),
     * с какой ролью, что сделал, состояние до и после. Имена — из user-service;
     * недоступен — остаётся только id.
     */
    @Transactional(readOnly = true)
    public java.util.List<OrderDtos.AdminAuditEntry> adminAudit(UUID orderId) {
        byId(orderId); // 404, если заказа нет
        java.util.List<Object[]> raw = repo.auditOf(orderId);
        java.util.Set<UUID> actors = new java.util.LinkedHashSet<>();
        for (Object[] r : raw) {
            UUID actor = toUuid(r[1]);
            if (actor != null) actors.add(actor);
        }
        java.util.Map<UUID, String> actorNames = actorNamesOf(actors);
        return raw.stream().map(r -> {
            UUID actor = toUuid(r[1]);
            return new OrderDtos.AdminAuditEntry(
                    toUuid(r[0]), actor, actor == null ? null : actorNames.get(actor),
                    (String) r[2], (String) r[3],
                    r[4] == null ? null : r[4].toString(),
                    r[5] == null ? null : r[5].toString(),
                    r[6] instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(r[6])),
                    anyInstant(r[7]));
        }).toList();
    }

    private java.util.Map<UUID, String> actorNamesOf(java.util.Collection<UUID> ids) {
        if (ids.isEmpty()) return java.util.Map.of();
        try {
            var response = grpc.user().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getUsersByIds(kz.foodsave.proto.user.GetUsersByIdsRequest.newBuilder()
                            .addAllUserIds(ids.stream().map(UUID::toString).toList()).build());
            java.util.Map<UUID, String> out = new java.util.HashMap<>();
            for (var user : response.getUsersList()) {
                String name = fullName(user.getFirstName(), user.getLastName());
                if (name == null || name.isBlank()) name = emptyToNull(user.getEmail());
                if (name == null) continue;
                out.put(UUID.fromString(user.getId()), name);
                if (!user.getKeycloakId().isBlank()) out.put(UUID.fromString(user.getKeycloakId()), name);
            }
            return out;
        } catch (Exception e) {
            log.warn("cannot resolve audit actors: {}", e.getMessage());
            return java.util.Map.of();
        }
    }

    private static long toLong(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }

    private static UUID toUuid(Object v) {
        if (v == null) return null;
        if (v instanceof UUID u) return u;
        return UUID.fromString(v.toString());
    }

    /** Hibernate 6 отдаёт timestamptz из нативного запроса как Instant или OffsetDateTime — берём оба. */
    private static Instant anyInstant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof java.time.OffsetDateTime odt) return odt.toInstant();
        if (v instanceof java.time.ZonedDateTime zdt) return zdt.toInstant();
        if (v instanceof java.sql.Timestamp ts) return ts.toInstant();
        if (v instanceof java.time.LocalDateTime ldt) return ldt.toInstant(java.time.ZoneOffset.UTC);
        return null;
    }

    @Transactional(readOnly = true)
    public OrderDtos.OrderSummaryResponse summary(UUID customerId, UUID orderId) {
        Order o = byId(orderId);
        if (!o.getCustomerId().equals(customerId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        return summaryOf(o).withBox(boxSnapshotOf(o.getBoxId()));
    }

    /** Сводка с таймлайном из order_status_history — с реальным временем CONFIRMED и READY. */
    private OrderDtos.OrderSummaryResponse summaryOf(Order o) {
        java.util.List<OrderStatusHistory> history;
        try {
            history = statusHistory.findByOrderIdOrderByOccurredAtAsc(o.getId());
        } catch (RuntimeException e) {
            log.warn("status history for order {} unavailable: {}", o.getId(), e.getMessage());
            history = java.util.List.of();
        }
        return OrderDtos.OrderSummaryResponse.from(o, history);
    }

    /**
     * Состав бокса для экрана заказа. Берётся через GetBoxTitles, а не через
     * публичный GetBox: тот не отдаёт распроданные боксы, а в заказе нужно
     * именно то, что человек купил. Недоступность box-service не роняет
     * экран — состав просто придёт пустым.
     */
    private OrderDtos.OrderSummaryResponse.BoxSnapshot boxSnapshotOf(UUID boxId) {
        if (boxId == null) return null;
        try {
            var response = grpc.box().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder()
                            .addBoxIds(boxId.toString()).build());
            if (response.getTitlesCount() == 0) return null;
            var t = response.getTitles(0);
            java.util.List<OrderDtos.OrderSummaryResponse.BoxLine> lines = t.getItemsList().stream()
                    .map(i -> new OrderDtos.OrderSummaryResponse.BoxLine(i.getName(), i.getQuantity()))
                    .toList();
            return new OrderDtos.OrderSummaryResponse.BoxSnapshot(
                    emptyToNull(t.getTitle()), emptyToNull(t.getImageUrl()),
                    emptyToNull(t.getDescription()), lines);
        } catch (Exception e) {
            log.warn("cannot load box composition for {}: {}", boxId, e.getMessage());
            return null;
        }
    }

    @Transactional(readOnly = true)
    public Page<Order> partnerOrders(UUID partnerId, Pageable pageable) {
        return repo.findByPartnerId(partnerId, pageable);
    }

    /**
     * Та же выдача, но с подписями для таблицы: имя и телефон покупателя,
     * название бокса. Соседние сервисы опрашиваются одним батчем на страницу,
     * а не вызовом на строку, и их недоступность не роняет список — подписи
     * просто приходят пустыми.
     */
    @Transactional(readOnly = true)
    public Page<OrderDtos.PartnerOrderRow> partnerOrderRows(UUID partnerId, Pageable pageable) {
        return partnerOrderRows(partnerId, pageable, true);
    }

    /**
     * @param fullContacts в списке сотруднику телефон маскируется: целиком он виден
     *                     в карточке конкретного заказа, а список с номерами всех
     *                     покупателей был бы готовой выгрузкой базы.
     */
    @Transactional(readOnly = true)
    public Page<OrderDtos.PartnerOrderRow> partnerOrderRows(UUID partnerId, Pageable pageable, boolean fullContacts) {
        Page<Order> page = partnerOrders(partnerId, pageable);
        java.util.Map<UUID, kz.foodsave.proto.user.UserResponse> customers = customersOf(page.getContent());
        java.util.Map<UUID, String> boxes = boxTitlesOf(page.getContent());
        java.util.Map<UUID, kz.foodsave.proto.box.BoxTitle> snapshots = boxSnapshotsOf(page.getContent());
        return page.map(o -> {
            var user = customers.get(o.getCustomerId());
            var snap = snapshots.get(o.getBoxId());
            String name = user == null ? null : fullName(user.getFirstName(), user.getLastName());
            return new OrderDtos.PartnerOrderRow(
                    o.getId(), o.getCustomerId(), o.getBoxId(),
                    name,
                    user == null ? null
                            : fullContacts ? emptyToNull(user.getPhone()) : mask(user.getPhone()),
                    boxes.get(o.getBoxId()),
                    o.getQuantity(), o.getTotalAmount(), o.getPartnerAmount(), o.getStatus(),
                    o.getPickupWindowStart(), o.getPickupWindowEnd(),
                    o.getPaymentId(), o.getCreatedAt(),
                    snap == null ? null : emptyToNull(snap.getImageUrl()));
        });
    }

    private java.util.Map<UUID, kz.foodsave.proto.user.UserResponse> customersOf(java.util.List<Order> orders) {
        java.util.List<String> ids = orders.stream()
                .map(o -> o.getCustomerId().toString()).distinct().toList();
        if (ids.isEmpty()) return java.util.Map.of();
        try {
            var response = grpc.user().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getUsersByIds(kz.foodsave.proto.user.GetUsersByIdsRequest.newBuilder()
                            .addAllUserIds(ids).build());
            java.util.Map<UUID, kz.foodsave.proto.user.UserResponse> byId = new java.util.HashMap<>();
            for (var user : response.getUsersList()) {
                byId.put(UUID.fromString(user.getId()), user);
                if (!user.getKeycloakId().isBlank()) {
                    byId.put(UUID.fromString(user.getKeycloakId()), user);
                }
            }
            addLegacyCustomers(byId, orders);
            return byId;
        } catch (Exception e) {
            log.warn("cannot resolve order customers: {}", e.getMessage());
            java.util.Map<UUID, kz.foodsave.proto.user.UserResponse> byId = new java.util.HashMap<>();
            addLegacyCustomers(byId, orders);
            return byId;
        }
    }

    /** Покупателей мини-аппа в user-service нет — их имя и телефон сохранены при переносе заказа. */
    private void addLegacyCustomers(java.util.Map<UUID, kz.foodsave.proto.user.UserResponse> byId,
                                    java.util.List<Order> orders) {
        java.util.List<UUID> missing = orders.stream().map(Order::getCustomerId).distinct()
                .filter(id -> !byId.containsKey(id)).toList();
        if (missing.isEmpty()) return;
        legacyLinks.customers(missing).forEach((id, c) -> byId.put(id,
                kz.foodsave.proto.user.UserResponse.newBuilder()
                        .setId(id.toString())
                        .setFirstName(c.name() == null ? "" : c.name())
                        .setPhone(c.phone() == null ? "" : c.phone())
                        .build()));
    }

    private java.util.Map<UUID, String> boxTitlesOf(java.util.List<Order> orders) {
        java.util.List<String> ids = orders.stream()
                .map(o -> o.getBoxId().toString()).distinct().toList();
        if (ids.isEmpty()) return java.util.Map.of();
        try {
            // Отдельная ручка вместо GetBox: та намеренно не отдаёт боксы,
            // которые уже нельзя купить, а подписать нужно именно их.
            var response = grpc.box().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder()
                            .addAllBoxIds(ids).build());
            java.util.Map<UUID, String> titles = new java.util.HashMap<>();
            for (var title : response.getTitlesList()) {
                String value = emptyToNull(title.getTitle());
                if (value != null) titles.put(UUID.fromString(title.getBoxId()), value);
            }
            return titles;
        } catch (Exception e) {
            log.warn("cannot resolve box titles: {}", e.getMessage());
            return java.util.Map.of();
        }
    }

    private static String fullName(String firstName, String lastName) {
        String name = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
        return name.isEmpty() ? null : name;
    }

    private void notifyPartnerNewOrder(Order o) {
        try {
            ws.convertAndSend("/topic/partner/" + o.getPartnerId() + "/orders",
                    OrderDtos.OrderResponse.from(o));
        } catch (Exception e) {
            log.warn("ws notify failed for order {}: {}", o.getId(), e.getMessage());
        }
    }

    private void publishCreated(Order o) {
        // Записываем в outbox в той же транзакции, что и Order. Реальная отправка в Rabbit
        // — через OutboxRelay (poller), что гарантирует at-least-once с дедупликацией на consumer'е.
        Display d = displayOf(o);
        outbox.enqueue(
                RabbitExchanges.ORDER_EVENTS,
                RabbitExchanges.Routing.ORDER_CREATED,
                new OrderCreatedEvent(
                        o.getId().toString(),
                        o.getCustomerId().toString(),
                        o.getPartnerId().toString(),
                        o.getBoxId().toString(),
                        o.getTotalAmount(),
                        o.getLocale(),
                        o.getOrderCode(),
                        o.getPickupWindowEnd() == null ? null : o.getPickupWindowEnd().toString(),
                        o.getPickupWindowStart() == null ? null : o.getPickupWindowStart().toString(),
                        d.boxTitle(), d.partnerName(), d.partnerAddress(), o.getQuantity(),
                        o.getCheckoutId()
                ),
                "ORDER_CREATED"
        );
    }

    private void publishStatusChanged(Order o, OrderStatus prev, String routing) {
        publishStatusChanged(o, prev, routing, null);
    }

    /** @param cancelledBy CUSTOMER / PARTNER / SYSTEM — заведению важно, кто отменил. */
    private void publishStatusChanged(Order o, OrderStatus prev, String routing, String cancelledBy) {
        publishStatusChanged(o, prev, routing, cancelledBy, null);
    }

    /** @param cancelReason текст причины от заведения — покупатель увидит его в уведомлении. */
    private void publishStatusChanged(Order o, OrderStatus prev, String routing,
                                      String cancelledBy, String cancelReason) {
        publishStatusChanged(o, prev, routing, cancelledBy, cancelReason, cancelReason);
    }

    /**
     * @param historyReason код причины для order_status_history — отдельно от cancelReason,
     *                      когда в историю нужно записать одно (ADMIN_CANCELLED), а покупателю
     *                      в уведомлении не показывать ничего.
     */
    private void publishStatusChanged(Order o, OrderStatus prev, String routing,
                                      String cancelledBy, String cancelReason, String historyReason) {
        publishStatusChanged(o, prev, routing, cancelledBy, cancelReason, historyReason,
                statusActor(routing, cancelledBy));
    }

    /**
     * @param historyActor кто сменил статус для order_status_history, когда он не выводится
     *                     из routing/cancelledBy (ручная выдача админом — ADMIN, а не PARTNER).
     */
    private void publishStatusChanged(Order o, OrderStatus prev, String routing,
                                      String cancelledBy, String cancelReason, String historyReason,
                                      String historyActor) {
        recordStatus(o, prev, historyActor, historyReason);
        Display d = displayOf(o);
        // Наличные исключены: по ним возврата на карту не бывает — платёж только
        // числился успешным, денег заведение ещё не брало.
        boolean refunded = isCancelledTerminal(o.getStatus())
                && (prev == OrderStatus.CONFIRMED || prev == OrderStatus.READY)
                && o.getPaymentId() != null
                && !o.isCash();
        outbox.enqueue(
                RabbitExchanges.ORDER_EVENTS,
                routing,
                new OrderStatusChangedEvent(
                        o.getId().toString(),
                        o.getPartnerId().toString(),
                        o.getCustomerId().toString(),
                        prev.name(),
                        o.getStatus().name(),
                        d.boxTitle(), d.partnerName(), o.getLocale(), refunded,
                        cancelledBy, o.getQuantity(), emptyToNull(cancelReason), o.getCheckoutId()
                ),
                "ORDER_STATUS_CHANGED"
        );
    }

    private void recordStatus(Order order, OrderStatus from, String actorType, String reasonCode) {
        statusHistory.save(new OrderStatusHistory(order.getId(), from, order.getStatus(), actorType, reasonCode));
        // Через recordStatus проходит каждое создание и каждая смена статуса —
        // отсюда же кормим живую доску заказов в админке.
        notifyAdminBoard(order);
    }

    /** STOMP-топик живой доски заказов: все заказы платформы, payload как у партнёрского топика. */
    public static final String ADMIN_ORDERS_TOPIC = "/topic/admin/orders";

    private static final Object ADMIN_WS_RESOURCE = new Object();

    /**
     * Отправка в {@link #ADMIN_ORDERS_TOPIC} после коммита: откатившийся заказ
     * (например, не прошла оплата при создании) на доску не попадает, а в
     * сообщении — итоговое состояние. Несколько переходов одного заказа в одной
     * транзакции (создание + подтверждение наличного) дают одно сообщение.
     */
    @SuppressWarnings("unchecked")
    private void notifyAdminBoard(Order order) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            sendToAdminBoard(order);
            return;
        }
        java.util.Map<UUID, Order> pending = (java.util.Map<UUID, Order>)
                org.springframework.transaction.support.TransactionSynchronizationManager.getResource(ADMIN_WS_RESOURCE);
        if (pending == null) {
            java.util.Map<UUID, Order> batch = new java.util.LinkedHashMap<>();
            org.springframework.transaction.support.TransactionSynchronizationManager.bindResource(ADMIN_WS_RESOURCE, batch);
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            batch.values().forEach(OrderService.this::sendToAdminBoard);
                        }

                        @Override
                        public void afterCompletion(int status) {
                            org.springframework.transaction.support.TransactionSynchronizationManager
                                    .unbindResourceIfPossible(ADMIN_WS_RESOURCE);
                        }
                    });
            pending = batch;
        }
        pending.put(order.getId(), order);
    }

    private void sendToAdminBoard(Order order) {
        try {
            ws.convertAndSend(ADMIN_ORDERS_TOPIC, OrderDtos.OrderResponse.from(order));
        } catch (Exception e) {
            log.warn("admin ws notify failed for order {}: {}", order.getId(), e.getMessage());
        }
    }

    private static String statusActor(String routing, String cancelledBy) {
        if (cancelledBy != null && !cancelledBy.isBlank()) return cancelledBy;
        if (RabbitExchanges.Routing.ORDER_COMPLETED.equals(routing)
                || "order.status.changed".equals(routing)) return "PARTNER";
        return "SYSTEM";
    }

    /** Подписи для уведомлений. Недоступный сосед — не повод не отправить событие. */
    private record Display(String boxTitle, String partnerName, String partnerAddress) {}

    private Display displayOf(Order o) {
        String boxTitle = null;
        String partnerName = null;
        String partnerAddress = null;
        try {
            var titles = grpc.box().withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder()
                            .addBoxIds(o.getBoxId().toString()).build());
            if (titles.getTitlesCount() > 0) boxTitle = emptyToNull(titles.getTitles(0).getTitle());
        } catch (Exception e) {
            log.debug("box title for event unavailable: {}", e.getMessage());
        }
        try {
            PartnerResponse p = grpc.partner().withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPartner(GetPartnerRequest.newBuilder().setId(o.getPartnerId().toString()).build());
            partnerName = emptyToNull(p.getName());
            partnerAddress = emptyToNull(p.getAddress());
        } catch (Exception e) {
            log.debug("partner for event unavailable: {}", e.getMessage());
        }
        return new Display(boxTitle, partnerName, partnerAddress);
    }

    /** Возврат остатка в бокс. Ошибка не роняет вызывающую операцию — бронь снимет sweeper. */
    private void releaseBox(Order o) {
        try {
            grpc.box().withDeadlineAfter(5, TimeUnit.SECONDS)
                    .releaseBox(ReleaseBoxRequest.newBuilder()
                            .setBoxId(o.getBoxId().toString())
                            .setOrderId(o.getId().toString())
                            .setQuantity(o.getQuantity())
                            .build());
        } catch (Exception e) {
            log.warn("box.releaseBox failed for order {}: {}", o.getId(), e.getMessage());
        }
    }

    private static Instant toInstant(com.google.protobuf.Timestamp ts) {
        if (ts == null) return null;
        return Instant.ofEpochSecond(ts.getSeconds(), ts.getNanos());
    }
}
