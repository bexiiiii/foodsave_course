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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Guest cart — without JWT. Stored in Redis under `cart:guest:{guestCartId}`,
 * TTL = guest-token TTL (24h). Merge on login via {@link #merge}.
 */
@Service
public class GuestCartService {

    private static final BigDecimal CENTS = new BigDecimal("100");

    private final CartRepository repo;
    private final GrpcClients grpc;
    private final CartService cartService;
    private final int maxItems;
    private final int maxQuantityPerItem;
    private final int guestMaxItems;
    private final int guestMaxPartners;

    public GuestCartService(CartRepository repo,
                            GrpcClients grpc,
                            CartService cartService,
                            @Value("${foodsave.cart.max-items-per-user:20}") int maxItems,
                            @Value("${foodsave.cart.max-quantity-per-item:20}") int maxQuantityPerItem,
                            @Value("${foodsave.cart.guest.max-items:5}") int guestMaxItems,
                            @Value("${foodsave.cart.guest.max-partners:2}") int guestMaxPartners) {
        this.repo = repo;
        this.grpc = grpc;
        this.cartService = cartService;
        this.maxItems = maxItems;
        this.maxQuantityPerItem = maxQuantityPerItem;
        this.guestMaxItems = guestMaxItems;
        this.guestMaxPartners = guestMaxPartners;
    }

    public UUID createEmpty() {
        UUID gid = UUID.randomUUID();
        repo.saveGuest(gid, Cart.empty(gid));
        return gid;
    }

    public Cart get(UUID guestCartId) {
        Cart cart = repo.findGuest(guestCartId)
                .orElseThrow(() -> new NotFoundException("GuestCart", guestCartId.toString()));
        if (cart.items().isEmpty()) return cart;
        return cartService.revalidate(cart);
    }

    public long ttlSeconds(UUID guestCartId) { return repo.ttlSecondsGuest(guestCartId); }

    public Cart addItem(UUID guestCartId, UUID boxId, int quantity) {
        if (quantity <= 0) throw new FoodSaveException("BAD_REQUEST", "quantity must be > 0");
        BoxResponse box = fetchBox(boxId);
        ensureAddable(box, quantity);

        Cart cart = repo.findGuest(guestCartId)
                .orElseThrow(() -> new NotFoundException("GuestCart", guestCartId.toString()));

        // guest-specific limits (tighter than user)
        Set<UUID> partners = new HashSet<>();
        cart.items().forEach(i -> partners.add(i.partnerId()));
        UUID newPartner = UUID.fromString(box.getPartnerId());
        if (cart.findItem(boxId).isEmpty()) {
            if (cart.items().size() >= guestMaxItems) {
                throw new ConflictException("GUEST_CART_FULL: max " + guestMaxItems + " items");
            }
            if (!partners.contains(newPartner) && partners.size() >= guestMaxPartners) {
                throw new ConflictException("GUEST_CART_PARTNER_LIMIT: max " + guestMaxPartners + " partners");
            }
        }

        CartItem newItem = new CartItem(
                boxId, newPartner, quantity,
                centsToAmount(box.getPriceCents()), box.getTitle(),
                null, null, null, null).withImage(box.getImageUrl());
        Cart updated = cart.withAddedItem(newItem, maxItems, maxQuantityPerItem);
        return repo.saveGuest(guestCartId, updated);
    }

    public Cart updateQuantity(UUID guestCartId, UUID boxId, int newQuantity) {
        Cart cart = repo.findGuest(guestCartId)
                .orElseThrow(() -> new NotFoundException("GuestCart", guestCartId.toString()));
        if (newQuantity > 0) {
            CartItem existing = cart.findItem(boxId)
                    .orElseThrow(() -> new NotFoundException("CartItem", boxId.toString()));
            if (newQuantity > existing.quantity()) {
                ensureAddable(fetchBox(boxId), newQuantity);
            }
        }
        Cart updated = cart.withUpdatedQuantity(boxId, newQuantity, maxQuantityPerItem);
        if (updated.items().isEmpty()) {
            repo.deleteGuest(guestCartId);
            return updated;
        }
        return repo.saveGuest(guestCartId, updated);
    }

    public Cart removeItem(UUID guestCartId, UUID boxId) {
        Cart cart = repo.findGuest(guestCartId)
                .orElseThrow(() -> new NotFoundException("GuestCart", guestCartId.toString()));
        Cart updated = cart.withoutItem(boxId);
        if (updated.items().isEmpty()) { repo.deleteGuest(guestCartId); return updated; }
        return repo.saveGuest(guestCartId, updated);
    }

    /**
     * Merge guest cart into authenticated user cart. Returns the merged user cart.
     * On user-cart limit overflow throws CART_MERGE_LIMIT with list of dropped boxes.
     */
    public MergeResult merge(UUID userId, UUID guestCartId) {
        Cart guest = repo.findGuest(guestCartId).orElse(null);
        if (guest == null || guest.items().isEmpty()) {
            // nothing to merge — just return current user cart
            Cart user = cartService.getOrEmpty(userId);
            return new MergeResult(user, java.util.List.of());
        }
        Cart user = repo.findByUserId(userId).orElseGet(() -> Cart.empty(userId));
        java.util.List<UUID> dropped = new java.util.ArrayList<>();
        Set<UUID> userPartners = new HashSet<>();
        user.items().forEach(i -> userPartners.add(i.partnerId()));
        for (CartItem g : guest.items()) {
            if (user.findItem(g.boxId()).isEmpty() && user.items().size() >= maxItems) {
                dropped.add(g.boxId());
                continue;
            }
            try {
                user = user.withAddedItem(
                        new CartItem(g.boxId(), g.partnerId(), g.quantity(),
                                g.priceSnapshot(), g.titleSnapshot(),
                                null, null, null, null).withImage(g.imageUrl()),
                        maxItems, maxQuantityPerItem);
                userPartners.add(g.partnerId());
            } catch (IllegalStateException e) {
                dropped.add(g.boxId());
            }
        }
        Cart saved = repo.save(user);
        repo.deleteGuest(guestCartId);
        return new MergeResult(saved, dropped);
    }

    private BoxResponse fetchBox(UUID boxId) {
        try {
            return grpc.box().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getBox(GetBoxRequest.newBuilder().setBoxId(boxId.toString()).build());
        } catch (Exception e) {
            throw new NotFoundException("Box", boxId.toString());
        }
    }

    private static void ensureAddable(BoxResponse box, int quantity) {
        if (!"AVAILABLE".equals(box.getStatus())) {
            throw new ConflictException("Box not available: " + box.getStatus());
        }
        if (box.getQuantityAvailable() < quantity) {
            throw new ConflictException("Insufficient stock: available=" + box.getQuantityAvailable());
        }
    }

    private static BigDecimal centsToAmount(long cents) {
        return new BigDecimal(cents).divide(CENTS, 2, RoundingMode.HALF_UP);
    }

    public record MergeResult(Cart merged, java.util.List<UUID> droppedBoxIds) {}
}
