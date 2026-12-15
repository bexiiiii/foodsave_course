package kz.foodsave.cartservice.application;

import kz.foodsave.cartservice.domain.Cart;
import kz.foodsave.cartservice.domain.CartItem;
import kz.foodsave.cartservice.domain.CartRepository;
import kz.foodsave.cartservice.grpc.GrpcClients;
import kz.foodsave.proto.box.BoxResponse;
import kz.foodsave.proto.box.GetBoxRequest;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class CartService {

    private static final Logger log = LoggerFactory.getLogger(CartService.class);
    private static final BigDecimal CENTS = new BigDecimal("100");

    private final CartRepository repo;
    private final GrpcClients grpc;
    private final CartRateLimiter rateLimiter;
    private final int maxItems;
    private final int maxQuantityPerItem;

    public CartService(CartRepository repo,
                       GrpcClients grpc,
                       CartRateLimiter rateLimiter,
                       @Value("${foodsave.cart.max-items-per-user:20}") int maxItems,
                       @Value("${foodsave.cart.max-quantity-per-item:20}") int maxQuantityPerItem) {
        this.repo = repo;
        this.grpc = grpc;
        this.rateLimiter = rateLimiter;
        this.maxItems = maxItems;
        this.maxQuantityPerItem = maxQuantityPerItem;
    }

    /** GET /cart — возвращает корзину после revalidation каждой позиции. */
    public Cart getOrEmpty(UUID userId) {
        rateLimiter.checkRead(userId);
        Cart cart = repo.findByUserId(userId).orElseGet(() -> Cart.empty(userId));
        if (cart.items().isEmpty()) return cart;
        return revalidate(cart);
    }

    /** POST /cart/items */
    public Cart addItem(UUID userId, UUID boxId, int quantity) {
        rateLimiter.checkAdd(userId);
        if (quantity <= 0) throw new FoodSaveException("BAD_REQUEST", "quantity must be > 0");

        BoxResponse box = fetchBox(boxId);
        ensureBoxAddable(box, quantity);

        Cart cart = repo.findByUserId(userId).orElseGet(() -> Cart.empty(userId));
        ensureBoxAddable(box, quantity + cart.findItem(boxId).map(CartItem::quantity).orElse(0));
        CartItem newItem = new CartItem(
                boxId,
                UUID.fromString(box.getPartnerId()),
                quantity,
                centsToAmount(box.getPriceCents()),
                box.getTitle(),
                null, null, null, null
        ).withImage(box.getImageUrl());
        try {
            Cart updated = cart.withAddedItem(newItem, maxItems, maxQuantityPerItem);
            return repo.save(updated);
        } catch (IllegalStateException e) {
            if ("CART_FULL".equals(e.getMessage())) {
                throw new ConflictException("CART_FULL", "В корзине уже " + maxItems + " позиций — это максимум");
            }
            throw e;
        }
    }

    /**
     * PATCH /cart/items/{boxId}. Позиции ещё нет (корзина истекла или «+»
     * нажали на карточке бокса) — кладём её, а не отвечаем 404: приложение
     * показывало «не удалось выполнить запрос» на обычном нажатии.
     */
    public Cart updateQuantity(UUID userId, UUID boxId, int newQuantity) {
        rateLimiter.checkAdd(userId);
        Cart cart = repo.findByUserId(userId).orElse(null);
        if (cart == null || cart.findItem(boxId).isEmpty()) {
            if (newQuantity <= 0) {
                return cart == null ? Cart.empty(userId) : cart;
            }
            return addItem(userId, boxId, newQuantity);
        }

        if (newQuantity > 0) {
            // проверяем актуальный остаток только если позиция увеличивается
            CartItem existing = cart.findItem(boxId)
                    .orElseThrow(() -> new NotFoundException("CartItem", boxId.toString()));
            if (newQuantity > existing.quantity()) {
                BoxResponse box = fetchBox(boxId);
                ensureBoxAddable(box, newQuantity);
            }
        }
        try {
            Cart updated = cart.withUpdatedQuantity(boxId, newQuantity, maxQuantityPerItem);
            if (updated.items().isEmpty()) {
                repo.delete(userId);
                return updated;
            }
            return repo.save(updated);
        } catch (IllegalStateException e) {
            if ("ITEM_NOT_IN_CART".equals(e.getMessage())) {
                throw new NotFoundException("CartItem", boxId.toString());
            }
            throw e;
        }
    }

    /** DELETE /cart/items/{boxId} */
    public Cart removeItem(UUID userId, UUID boxId) {
        // Удалять из пустой корзины — не ошибка: результат тот же.
        Cart cart = repo.findByUserId(userId).orElse(null);
        if (cart == null) return Cart.empty(userId);
        Cart updated = cart.withoutItem(boxId);
        if (updated.items().isEmpty()) {
            repo.delete(userId);
        } else {
            repo.save(updated);
        }
        return updated;
    }

    /** Что поменялось при «Исправить корзину». */
    public record FixedItem(UUID boxId, String title, String reason, String text,
                            Integer quantityBefore, Integer quantityAfter) {}

    public record FixResult(Cart cart, java.util.List<FixedItem> removed, java.util.List<FixedItem> reduced) {}

    /**
     * «Исправить корзину»: распроданное, снятое с продажи и просроченное
     * убираем, а там, где осталось меньше, чем в корзине, уменьшаем
     * количество до остатка. После этого корзину можно оформлять.
     */
    public FixResult fixUnavailable(UUID userId) {
        Cart stored = repo.findByUserId(userId).orElse(null);
        if (stored == null || stored.items().isEmpty()) {
            return new FixResult(Cart.empty(userId), java.util.List.of(), java.util.List.of());
        }
        Cart checked = revalidate(stored);
        java.util.List<CartItem> keep = new java.util.ArrayList<>();
        java.util.List<FixedItem> removed = new java.util.ArrayList<>();
        java.util.List<FixedItem> reduced = new java.util.ArrayList<>();
        for (CartItem it : checked.items()) {
            if (!Boolean.TRUE.equals(it.unavailable())) {
                keep.add(clean(it, it.quantity()));
                continue;
            }
            String reason = it.unavailableReason();
            Integer left = it.quantityAvailable();
            String text = kz.foodsave.cartservice.api.dto.CartDtos.CartItemResponse.unavailableText(reason);
            if ("quantity_changed".equals(reason) && left != null && left > 0) {
                keep.add(clean(it, left));
                reduced.add(new FixedItem(it.boxId(), it.titleSnapshot(), reason,
                        "Осталось " + left + " шт. — количество уменьшено", it.quantity(), left));
            } else {
                removed.add(new FixedItem(it.boxId(), it.titleSnapshot(), reason, text, it.quantity(), 0));
            }
        }
        Cart updated = new Cart(userId, keep, Instant.now());
        if (keep.isEmpty()) {
            repo.delete(userId);
            return new FixResult(updated, removed, reduced);
        }
        repo.save(updated);
        return new FixResult(revalidate(updated), removed, reduced);
    }

    /** Позиция без флагов проверки — они не хранятся, считаются на лету. */
    private static CartItem clean(CartItem it, int quantity) {
        return new CartItem(it.boxId(), it.partnerId(), quantity, it.priceSnapshot(), it.titleSnapshot(),
                null, null, null, null, it.imageUrl(), null);
    }

    /** DELETE /cart */
    public void clear(UUID userId) {
        repo.delete(userId);
    }

    public long ttlSeconds(UUID userId) {
        return repo.ttlSeconds(userId);
    }

    // ────────────────────────── revalidation ──────────────────────────

    /**
     * Для каждой позиции делаем gRPC GetBox. Помечаем:
     *   unavailable=true если status != AVAILABLE или quantityAvailable < cart_quantity
     *                      или текущее время > pickup_window_end
     *   priceChanged=true если actualPrice != snapshot
     * Результат НЕ сохраняется в Redis — это on-the-fly view.
     */
    public Cart revalidate(Cart cart) {
        if (cart.items().isEmpty()) return cart;
        java.util.List<CartItem> validated = new java.util.ArrayList<>(cart.items().size());
        Instant now = Instant.now();
        for (CartItem it : cart.items()) {
            try {
                BoxResponse box = fetchBox(it.boxId());
                String status = box.getStatus();
                boolean unavailable = false;
                String reason = null;
                if ("ARCHIVED".equals(status)) {
                    unavailable = true; reason = "archived";
                } else if ("SOLD_OUT".equals(status) || box.getQuantityAvailable() <= 0) {
                    unavailable = true; reason = "sold_out";
                } else if ("UNAVAILABLE".equals(status)) {
                    unavailable = true; reason = "partner_inactive";
                } else if (!"AVAILABLE".equals(status)) {
                    unavailable = true; reason = "unavailable";
                } else if (box.getQuantityAvailable() < it.quantity()) {
                    unavailable = true; reason = "quantity_changed";
                } else if (box.hasPickupWindowEnd()) {
                    long endSec = box.getPickupWindowEnd().getSeconds();
                    if (endSec > 0 && now.getEpochSecond() > endSec) {
                        unavailable = true; reason = "pickup_window_expired";
                    }
                }
                BigDecimal current = centsToAmount(box.getPriceCents());
                boolean priceChanged = !unavailable
                        && it.priceSnapshot() != null
                        && current.compareTo(it.priceSnapshot()) != 0;
                validated.add(it.withValidation(unavailable, reason, priceChanged, current)
                        .withImage(box.getImageUrl())
                        .withStock(box.getQuantityAvailable()));
            } catch (Exception e) {
                log.warn("revalidate failed for box {}: {}", it.boxId(), e.getMessage());
                validated.add(it.withValidation(true, "unknown", false, null));
            }
        }
        return new Cart(cart.userId(), validated, cart.updatedAt());
    }

    // ────────────────────────── helpers ──────────────────────────

    private BoxResponse fetchBox(UUID boxId) {
        try {
            return grpc.box().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getBox(GetBoxRequest.newBuilder().setBoxId(boxId.toString()).build());
        } catch (Exception e) {
            throw new ConflictException("BOX_UNAVAILABLE", "Бокс больше не продаётся");
        }
    }

    private void ensureBoxAddable(BoxResponse box, int quantity) {
        if (box.hasPickupWindowEnd() && box.getPickupWindowEnd().getSeconds() <= Instant.now().getEpochSecond()) {
            throw new ConflictException("PICKUP_WINDOW_PASSED", "Время выдачи этого бокса уже закончилось");
        }
        if (!"AVAILABLE".equals(box.getStatus())) {
            throw new ConflictException("BOX_UNAVAILABLE", "SOLD_OUT".equals(box.getStatus())
                    ? "Этот бокс уже разобрали" : "Бокс сейчас не продаётся");
        }
        if (box.getQuantityAvailable() < quantity) {
            throw new ConflictException("INSUFFICIENT_STOCK",
                    "Осталось только " + box.getQuantityAvailable() + " шт.");
        }
    }

    private static BigDecimal centsToAmount(long cents) {
        return new BigDecimal(cents).divide(CENTS, 2, RoundingMode.HALF_UP);
    }
}
