package kz.foodsave.cartservice.application;

import kz.foodsave.cartservice.api.dto.CartDtos;
import kz.foodsave.cartservice.domain.Cart;
import kz.foodsave.cartservice.domain.CartItem;
import kz.foodsave.cartservice.domain.CartRepository;
import kz.foodsave.shared.domain.exception.ConflictException;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import kz.foodsave.proto.order.CreateOrderRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.cartservice.grpc.GrpcClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Checkout — оформление заказа(ов) из корзины.
 *
 * <p>Each cart item becomes a persisted order in order-service. The response
 * includes both stable order IDs and payment URLs.</p>
 */
@Service
public class CheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);

    private final CartService cartService;
    private final CartRateLimiter rateLimiter;
    private final CartRepository repo;
    private final GrpcClients grpc;

    public CheckoutService(CartService cartService,
                           CartRateLimiter rateLimiter,
                           CartRepository repo,
                           GrpcClients grpc) {
        this.cartService = cartService;
        this.rateLimiter = rateLimiter;
        this.repo = repo;
        this.grpc = grpc;
    }

    public CartDtos.CheckoutResponse checkout(UUID userId, String idempotencyKey) {
        rateLimiter.checkCheckout(userId);
        Cart cart = cartService.getOrEmpty(userId);   // includes revalidation
        if (cart.items().isEmpty()) {
            throw new ConflictException("CART_EMPTY", "Корзина пуста");
        }
        if (cart.hasUnavailable()) {
            log.info("Checkout blocked for user {}: cart has unavailable items", userId);
            throw new ConflictException("CART_HAS_UNAVAILABLE",
                    "В корзине есть недоступные позиции. Уберите их — POST /api/v1/cart/fix — и оформите заказ снова");
        }

        // Multi-partner: группируем и создаём заказ per partner
        Map<UUID, List<CartItem>> byPartner = cart.groupByPartner();
        List<UUID> orderIds = new ArrayList<>(byPartner.size());
        List<CartDtos.CheckoutOrder> createdOrders = new ArrayList<>();
        List<UUID> failedPartners = new ArrayList<>();
        BigDecimal totalCharged = BigDecimal.ZERO;

        for (Map.Entry<UUID, List<CartItem>> e : byPartner.entrySet()) {
            UUID partnerId = e.getKey();
            for (CartItem item : e.getValue()) {
                try {
                    OrderResponse order = grpc.order().withDeadlineAfter(20, java.util.concurrent.TimeUnit.SECONDS)
                            .createOrder(CreateOrderRequest.newBuilder()
                                    .setCustomerId(userId.toString())
                                    .setBoxId(item.boxId().toString())
                                    .setQuantity(item.quantity())
                                    .setLocale("ru")
                                    .setIdempotencyKey(idempotencyKey + ":" + item.boxId())
                                    .build());
                    UUID orderId = UUID.fromString(order.getId());
                    BigDecimal amount = BigDecimal.valueOf(order.getTotalAmountCents(), 2);
                    orderIds.add(orderId);
                    createdOrders.add(new CartDtos.CheckoutOrder(
                            orderId, partnerId, order.getPaymentUrl(), amount));
                    totalCharged = totalCharged.add(amount);
                } catch (Exception ex) {
                    if (ex instanceof StatusRuntimeException grpcError
                            && grpcError.getStatus().getCode() == Status.Code.FAILED_PRECONDITION
                            && grpcError.getStatus().getDescription() != null) {
                        throw new ConflictException("BOOKING_RESTRICTED",
                                grpcError.getStatus().getDescription());
                    }
                    log.warn("checkout failed for partner {} box {}: {}",
                            partnerId, item.boxId(), ex.getMessage());
                    if (!failedPartners.contains(partnerId)) failedPartners.add(partnerId);
                }
            }
        }

        if (failedPartners.isEmpty()) {
            // Полный успех — очищаем корзину
            repo.delete(userId);
        }
        return new CartDtos.CheckoutResponse(orderIds, createdOrders, totalCharged, failedPartners);
    }
}
