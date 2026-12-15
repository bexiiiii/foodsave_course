package kz.foodsave.cartservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.cartservice.application.CartService;
import kz.foodsave.cartservice.domain.Cart;
import kz.foodsave.cartservice.domain.CartItem;
import kz.foodsave.proto.cart.CartResponse;
import kz.foodsave.proto.cart.CartServiceGrpc;
import kz.foodsave.proto.cart.ClearCartRequest;
import kz.foodsave.proto.cart.ClearCartResponse;
import kz.foodsave.proto.cart.GetCartRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

@Component
public class CartGrpcService extends CartServiceGrpc.CartServiceImplBase {

    private static final BigDecimal CENTS = new BigDecimal("100");

    private final CartService cart;

    public CartGrpcService(CartService cart) {
        this.cart = cart;
    }

    @Override
    public void getCart(GetCartRequest req, StreamObserver<CartResponse> obs) {
        UUID userId = UUID.fromString(req.getUserId());
        Cart c = cart.getOrEmpty(userId);
        long ttl = cart.ttlSeconds(userId);

        CartResponse.Builder b = CartResponse.newBuilder()
                .setUserId(userId.toString())
                .setTotalCents(c.total().multiply(CENTS).longValueExact())
                .setTtlSeconds(ttl < 0 ? 0 : ttl)
                .setHasUnavailable(c.hasUnavailable());

        for (CartItem it : c.items()) {
            kz.foodsave.proto.cart.CartItem.Builder ib = kz.foodsave.proto.cart.CartItem.newBuilder()
                    .setBoxId(it.boxId().toString())
                    .setPartnerId(it.partnerId().toString())
                    .setQuantity(it.quantity())
                    .setPriceCents(it.priceSnapshot() == null
                            ? 0L
                            : it.priceSnapshot().multiply(CENTS).longValueExact())
                    .setTitleSnapshot(it.titleSnapshot() == null ? "" : it.titleSnapshot())
                    .setUnavailable(Boolean.TRUE.equals(it.unavailable()))
                    .setUnavailableReason(it.unavailableReason() == null ? "" : it.unavailableReason())
                    .setPriceChanged(Boolean.TRUE.equals(it.priceChanged()));
            if (it.currentPrice() != null) {
                ib.setCurrentPriceCents(it.currentPrice().multiply(CENTS).longValueExact());
            }
            b.addItems(ib);
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void clearCart(ClearCartRequest req, StreamObserver<ClearCartResponse> obs) {
        cart.clear(UUID.fromString(req.getUserId()));
        obs.onNext(ClearCartResponse.newBuilder().setCleared(true).build());
        obs.onCompleted();
    }
}
