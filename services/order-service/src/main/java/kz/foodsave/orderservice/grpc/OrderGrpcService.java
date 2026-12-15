package kz.foodsave.orderservice.grpc;

import com.google.protobuf.Timestamp;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.orderservice.api.dto.OrderDtos;
import kz.foodsave.orderservice.application.OrderService;
import kz.foodsave.orderservice.domain.Order;
import kz.foodsave.proto.order.GetOrderRequest;
import kz.foodsave.proto.order.CreateOrderRequest;
import kz.foodsave.proto.order.GetOrderStatsRequest;
import kz.foodsave.proto.order.GetOrdersByPartnerRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.proto.order.OrderStatsResponse;
import kz.foodsave.proto.order.OrderStatus;
import kz.foodsave.proto.order.OrdersResponse;
import kz.foodsave.proto.order.UpdateOrderStatusRequest;
import kz.foodsave.proto.order.ValidateOrderCodeRequest;
import kz.foodsave.proto.order.ValidateOrderCodeResponse;
import kz.foodsave.proto.order.ValidatePickupTokenRequest;
import kz.foodsave.proto.order.ConfirmPickupRequest;
import kz.foodsave.proto.order.PickupOrderResponse;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.idempotency.IdempotencyService;
import kz.foodsave.shared.security.idempotency.IdempotentResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Component
public class OrderGrpcService extends OrderServiceGrpc.OrderServiceImplBase {

    private static final String CREATE_ENDPOINT = "gRPC OrderService/CreateOrder";
    private static final Duration IDEM_TTL = Duration.ofHours(24);

    private final OrderService service;
    private final IdempotencyService idempotency;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public OrderGrpcService(OrderService service, ObjectProvider<IdempotencyService> idempotency,
                            javax.sql.DataSource dataSource) {
        this.service = service;
        this.idempotency = idempotency.getIfAvailable(NoopIdempotencyService::new);
        // Основной DataSource (как в LegacyOrderLinks): у моста к старой базе свой JdbcTemplate.
        this.jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
    }

    /** Покупателей за вызов — вызывающий режет список на пачки. */
    static final int HISTORY_MAX_CUSTOMERS = 1000;
    /** Последних разных боксов на покупателя — по ним ищут любимые категории. */
    static final int HISTORY_MAX_BOXES = 20;

    /**
     * Где покупатели уже брали боксы: заведения с числом заказов и последние разные
     * боксы. Неоплаченные (PENDING) и отменённые не считаются — это не опыт покупки.
     */
    @Override
    public void getCustomerOrderHistory(kz.foodsave.proto.order.CustomerOrderHistoryRequest req,
                                        StreamObserver<kz.foodsave.proto.order.CustomerOrderHistoryResponse> obs) {
        try {
            if (req.getCustomerIdsCount() > HISTORY_MAX_CUSTOMERS) {
                throw new IllegalArgumentException("too many customer_ids (max " + HISTORY_MAX_CUSTOMERS + ")");
            }
            String[] ids = req.getCustomerIdsList().stream().map(UUID::fromString).distinct()
                    .map(UUID::toString).toArray(String[]::new);
            var out = kz.foodsave.proto.order.CustomerOrderHistoryResponse.newBuilder();
            if (ids.length > 0) {
                int days = req.getDays() <= 0 ? 180 : Math.min(req.getDays(), 730);
                java.sql.Timestamp since = java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(days)));
                java.util.Map<String, kz.foodsave.proto.order.CustomerOrderHistory.Builder> byCustomer =
                        new java.util.LinkedHashMap<>();
                jdbc.query("""
                        SELECT customer_id, partner_id, COUNT(*) AS orders
                          FROM orders.orders
                         WHERE customer_id = ANY(CAST(? AS uuid[])) AND created_at >= ?
                           AND status IN ('CONFIRMED', 'READY', 'COMPLETED')
                         GROUP BY customer_id, partner_id
                        """, (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                        byCustomer.computeIfAbsent(rs.getString("customer_id"),
                                        k -> kz.foodsave.proto.order.CustomerOrderHistory.newBuilder().setCustomerId(k))
                                .addPartners(kz.foodsave.proto.order.PartnerOrderCount.newBuilder()
                                        .setPartnerId(rs.getString("partner_id"))
                                        .setOrders(rs.getInt("orders"))),
                        ids, since);
                jdbc.query("""
                        SELECT customer_id, box_id FROM (
                            SELECT customer_id, box_id,
                                   ROW_NUMBER() OVER (PARTITION BY customer_id ORDER BY MAX(created_at) DESC) AS rn
                              FROM orders.orders
                             WHERE customer_id = ANY(CAST(? AS uuid[])) AND created_at >= ?
                               AND status IN ('CONFIRMED', 'READY', 'COMPLETED')
                             GROUP BY customer_id, box_id
                        ) t WHERE rn <= ?
                        """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    var b = byCustomer.get(rs.getString("customer_id"));
                    if (b != null) b.addRecentBoxIds(rs.getString("box_id"));
                }, ids, since, HISTORY_MAX_BOXES);
                byCustomer.values().forEach(out::addCustomers);
            }
            obs.onNext(out.build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void createOrder(CreateOrderRequest req, StreamObserver<OrderResponse> obs) {
        try {
            if (req.getIdempotencyKey().isBlank()) {
                throw new IllegalArgumentException("idempotency_key is required");
            }
            String actorId = req.getCustomerId();
            String requestHash = sha256(actorId + "|" + req.getBoxId() + "|"
                    + req.getQuantity() + "|" + req.getLocale());
            Optional<IdempotentResponse> cached = idempotency.findByKey(
                    req.getIdempotencyKey(), actorId, CREATE_ENDPOINT);
            if (cached.isPresent()) {
                if (!idempotency.matches(cached.get(), requestHash)) {
                    obs.onError(Status.ALREADY_EXISTS
                            .withDescription("Idempotency key was used with another request")
                            .asRuntimeException());
                    return;
                }
                OrderResponse response = OrderResponse.parseFrom(
                        Base64.getDecoder().decode(cached.get().responseBody()));
                obs.onNext(response);
                obs.onCompleted();
                return;
            }
            OrderService.CreatedOrder created = service.create(
                    UUID.fromString(actorId),
                    new OrderDtos.CreateOrderRequest(UUID.fromString(req.getBoxId()), req.getQuantity(), false),
                    req.getLocale().isBlank() ? "ru" : req.getLocale());
            OrderResponse.Builder response = toProto(created.order()).toBuilder();
            if (created.paymentUrl() != null) response.setPaymentUrl(created.paymentUrl());
            OrderResponse result = response.build();
            idempotency.save(req.getIdempotencyKey(), actorId, CREATE_ENDPOINT, requestHash,
                    Base64.getEncoder().encodeToString(result.toByteArray()), IDEM_TTL);
            obs.onNext(result);
            obs.onCompleted();
        } catch (FoodSaveException e) {
            obs.onError(Status.FAILED_PRECONDITION.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            obs.onError(Status.INTERNAL.withDescription("Order creation failed").withCause(e).asRuntimeException());
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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

    @Override
    public void getOrder(GetOrderRequest req, StreamObserver<OrderResponse> obs) {
        try {
            obs.onNext(toProto(service.byId(UUID.fromString(req.getId()))));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void updateOrderStatus(UpdateOrderStatusRequest req, StreamObserver<OrderResponse> obs) {
        // в Phase 2.2 поддержим переход CONFIRMED → READY через service.markReady()
        try {
            Order o = service.byId(UUID.fromString(req.getId()));
            if (req.getNewStatus() == OrderStatus.READY) {
                o = service.markReady(o.getPartnerId(), o.getId());
            } else {
                obs.onError(Status.UNIMPLEMENTED
                        .withDescription("status transition not supported via gRPC: " + req.getNewStatus())
                        .asRuntimeException());
                return;
            }
            obs.onNext(toProto(o));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void getOrdersByPartner(GetOrdersByPartnerRequest req, StreamObserver<OrdersResponse> obs) {
        OrdersResponse.Builder b = OrdersResponse.newBuilder();
        service.partnerOrders(UUID.fromString(req.getPartnerId()), PageRequest.of(0, 200))
                .forEach(o -> b.addOrders(toProto(o)));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void validateOrderCode(ValidateOrderCodeRequest req, StreamObserver<ValidateOrderCodeResponse> obs) {
        UUID partnerId = UUID.fromString(req.getActorPartnerId());
        OrderDtos.ValidateResponse r = service.validateCode(partnerId, req.getOrderCode());
        ValidateOrderCodeResponse.Builder b = ValidateOrderCodeResponse.newBuilder()
                .setValid(r.valid())
                .setOrderId(r.orderId() == null ? "" : r.orderId().toString())
                .setErrorMessage(r.error() == null ? "" : r.error());
        if (r.statusAfter() != null) b.setStatusAfter(OrderStatus.valueOf(r.statusAfter().name()));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void validatePickupToken(ValidatePickupTokenRequest req,
                                    StreamObserver<PickupOrderResponse> obs) {
        PickupOrderResponse.Builder b = PickupOrderResponse.newBuilder();
        try {
            UUID partnerId = UUID.fromString(req.getActorPartnerId());
            OrderDtos.PickupOrderResponse r = service.scanPickup(partnerId, req.getToken());
            long cents = r.totalAmount() == null ? 0L : r.totalAmount().movePointRight(2).longValueExact();
            b.setValid(true)
                    .setOrderId(r.orderId().toString())
                    .setPartnerId(r.partnerId().toString())
                    .setStatus(OrderStatus.valueOf(r.status().name()))
                    .setQuantity(r.quantity())
                    .setTotalAmountCents(cents);
        } catch (FoodSaveException e) {
            b.setValid(false).setErrorMessage(e.getMessage());
        } catch (IllegalArgumentException e) {
            b.setValid(false).setErrorMessage("invalid actor_partner_id");
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void confirmPickup(ConfirmPickupRequest req, StreamObserver<OrderResponse> obs) {
        try {
            UUID partnerId = UUID.fromString(req.getActorPartnerId());
            Order o = service.confirmPickup(partnerId, UUID.fromString(req.getOrderId()));
            obs.onNext(toProto(o));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (FoodSaveException e) {
            obs.onError(Status.FAILED_PRECONDITION.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void getOrderStats(GetOrderStatsRequest req, StreamObserver<OrderStatsResponse> obs) {
        // В Phase 2.2 — заглушка. Полная реализация в analytics-service / Phase 3.
        obs.onNext(OrderStatsResponse.newBuilder().build());
        obs.onCompleted();
    }

    /**
     * В gRPC-контракте статусов меньше, чем в домене: неявка, истёкший заказ и все виды отмены
     * для потребителей (дашборд заведения, касса) — «отменён». Раньше здесь стоял valueOf по имени,
     * и список заказов заведения падал целиком, как только среди них появлялся NO_SHOW.
     */
    private static OrderStatus protoStatus(kz.foodsave.orderservice.domain.OrderStatus status) {
        if (status == null) return OrderStatus.ORDER_STATUS_UNSPECIFIED;
        return switch (status) {
            case PENDING -> OrderStatus.PENDING;
            case CONFIRMED -> OrderStatus.CONFIRMED;
            case READY -> OrderStatus.READY;
            case COMPLETED -> OrderStatus.COMPLETED;
            case CANCELLED, CANCELLED_EARLY, CANCELLED_LATE, EXPIRED, NO_SHOW, PARTNER_CANCELLED -> OrderStatus.CANCELLED;
        };
    }

    private static OrderResponse toProto(Order o) {
        long totalCents = o.getTotalAmount() == null ? 0L
                : o.getTotalAmount().movePointRight(2).longValueExact();
        return OrderResponse.newBuilder()
                .setId(o.getId().toString())
                .setPartnerId(o.getPartnerId().toString())
                .setCustomerId(o.getCustomerId().toString())
                .setBoxId(o.getBoxId().toString())
                .setQuantity(o.getQuantity())
                .setTotalAmountCents(totalCents)
                .setStatus(protoStatus(o.getStatus()))
                .setPickupWindowStart(toTs(o.getPickupWindowStart()))
                .setPickupWindowEnd(toTs(o.getPickupWindowEnd()))
                .setCreatedAt(toTs(o.getCreatedAt()))
                .build();
    }

    private static Timestamp toTs(Instant i) {
        if (i == null) return Timestamp.getDefaultInstance();
        return Timestamp.newBuilder().setSeconds(i.getEpochSecond()).setNanos(i.getNano()).build();
    }
}
