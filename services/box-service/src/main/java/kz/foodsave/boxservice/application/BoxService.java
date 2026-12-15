package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxItem;
import kz.foodsave.boxservice.domain.BoxRepository;
import kz.foodsave.boxservice.domain.BoxReservation;
import kz.foodsave.boxservice.domain.BoxReservationRepository;
import kz.foodsave.boxservice.domain.BoxStatus;
import kz.foodsave.boxservice.domain.PricingMode;
import kz.foodsave.shared.domain.event.box.BoxCreatedEvent;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
@Transactional
public class BoxService {

    private static final Logger log = LoggerFactory.getLogger(BoxService.class);
    private static final long LOCK_WAIT_MS = 2000;
    private static final long LOCK_LEASE_MS = 5000;

    private final BoxRepository boxes;
    private final BoxReservationRepository reservations;
    private final RedissonClient redisson;
    private final EventPublisher events;
    private final BoxHistoryRecorder history;
    private final BoxVisibilityService visibility;
    private final kz.foodsave.boxservice.grpc.PartnerCategoryClient partnerDirectory;

    public BoxService(BoxRepository boxes, BoxReservationRepository reservations,
                      RedissonClient redisson, EventPublisher events,
                      BoxHistoryRecorder history, BoxVisibilityService visibility,
                      kz.foodsave.boxservice.grpc.PartnerCategoryClient partnerDirectory) {
        this.boxes = boxes;
        this.reservations = reservations;
        this.redisson = redisson;
        this.events = events;
        this.history = history;
        this.visibility = visibility;
        this.partnerDirectory = partnerDirectory;
    }


    @Transactional(readOnly = true)
    public Box byId(UUID id) {
        Box box = boxes.findById(id).orElseThrow(() -> new NotFoundException("Box", id.toString()));
        box.getItems().size();
        return box;
    }

    @Transactional(readOnly = true)
    public Box publicById(UUID id) {
        if (!visibility.isVisibleToCustomer(id)) {
            throw new NotFoundException("Box", id.toString());
        }
        return byId(id);
    }

    @Transactional(readOnly = true)
    public List<Object[]> countAvailable(List<UUID> partnerIds) {
        return partnerIds.isEmpty() ? List.of() : boxes.countAvailableByPartners(partnerIds);
    }

    @Transactional(readOnly = true)
    public List<Box> listVisibleByPartner(UUID partnerId) {
        return initializeItems(visibility.visibleBoxesByPartner(partnerId));
    }

    @Transactional(readOnly = true)
    public List<Box> listByPartner(UUID partnerId, boolean includeUnavailable) {
        List<Box> result = includeUnavailable
                ? boxes.findByPartnerId(partnerId)
                : boxes.findByPartnerIdAndStatusNot(partnerId, BoxStatus.ARCHIVED);
        return initializeItems(result);
    }

    @Transactional(readOnly = true)
    public Page<Box> listForAdmin(String query, Pageable pageable) {
        Page<Box> page = query == null || query.isBlank()
                ? boxes.findAllByOrderByCreatedAtDesc(pageable)
                : boxes.findByTitleContainingIgnoreCaseOrPartnerNameDenormContainingIgnoreCaseOrderByCreatedAtDesc(
                        query.trim(), query.trim(), pageable);
        initializeItems(page.getContent());
        return page;
    }

    /**
     * Конец окна выдачи, продлённый до закрытия заведения, если его поставили на самый
     * край суток (см. {@link PickupWindowExtension}). График спрашиваем, только когда
     * конец действительно на краю: остальные боксы не ждут partner-service.
     */
    private java.time.Instant pickupEndUntilClosing(UUID partnerId, java.time.Instant start, java.time.Instant end) {
        if (end == null || PickupWindowExtension.extend(start, end, EVERY_DAY_PAST_MIDNIGHT).equals(end)) return end;
        java.time.Instant extended = PickupWindowExtension.extend(start, end, partnerDirectory.hoursOf(partnerId));
        if (!extended.equals(end)) {
            log.info("box pickup end {} moved to venue closing {} for partner {}", end, extended, partnerId);
        }
        return extended;
    }

    /** Условный график «каждый день до часа ночи» — дешёвая проверка, что конец окна на краю суток. */
    private static final java.util.Map<Integer, PickupWindowExtension.Day> EVERY_DAY_PAST_MIDNIGHT;
    static {
        java.util.Map<Integer, PickupWindowExtension.Day> m = new java.util.HashMap<>();
        for (int d = 1; d <= 7; d++) {
            m.put(d, new PickupWindowExtension.Day(true, java.time.LocalTime.of(9, 0), java.time.LocalTime.of(1, 0)));
        }
        EVERY_DAY_PAST_MIDNIGHT = java.util.Map.copyOf(m);
    }

    public Box create(UUID partnerId, BoxDtos.CreateBoxRequest req) {
        if (req.pickupWindowEnd().isBefore(req.pickupWindowStart())) {
            throw new FoodSaveException("BAD_REQUEST", "pickupWindowEnd must be after pickupWindowStart");
        }
        Box b = new Box(partnerId, req.title(), req.price(), req.quantity(),
                req.pickupWindowStart(), pickupEndUntilClosing(partnerId, req.pickupWindowStart(), req.pickupWindowEnd()));
        b.setDescription(req.description());
        if (req.pricingMode() != null) b.setPricingMode(req.pricingMode());
        b.setDiscountPercent(req.discountPercent());
        b.setImageUrl(req.imageUrl());
        if (req.imageUrls() != null) b.setImageUrls(req.imageUrls());
        if (req.foodCategories() != null) b.setFoodCategories(req.foodCategories());
        if (req.dietaryTags() != null) b.setDietaryTags(req.dietaryTags());
        if (req.originalPrice() != null && req.originalPrice().signum() > 0) b.setOriginalPrice(req.originalPrice());

        if (req.items() != null) {
            for (BoxDtos.BoxItemRequest it : req.items()) {
                b.addItem(snapshotItem(it));
            }
        }
        if (b.getPricingMode() == PricingMode.PERCENTAGE) {
            b.setPrice(computePercentagePrice(b));
        }
        if (req.originalPrice() != null) requireOriginalNotBelowPrice(b);
        // Админ может завести бокс скрытым: «до проверки», без выхода в ленту.
        boolean hidden = Boolean.TRUE.equals(req.hidden());
        if (hidden) b.hide();
        // Имя заведения хранится в строке бокса: по нему ищут и его показывают
        // в ленте. Раньше при создании его никто не заполнял.
        var partner = partnerDirectory.infoOf(java.util.List.of(partnerId)).get(partnerId);
        if (partner != null && partner.name() != null) b.setPartnerNameDenorm(partner.name());
        Box saved = boxes.saveAndFlush(b);
        // Точка бокса — копия точки заведения. Без неё бокс не попадал ни
        // в поиск по радиусу, ни в сортировку по расстоянию.
        if (partner != null && partner.hasLocation()) {
            boxes.setGeoPoint(saved.getId(), partner.latitude(), partner.longitude());
        }
        // Скрытый бокс не анонсируем: BOX_CREATED рассылает пуш подписчикам заведения.
        if (hidden) return saved;
        events.publish(
                RabbitExchanges.BOX_EVENTS,
                RabbitExchanges.Routing.BOX_CREATED,
                new BoxCreatedEvent(
                        saved.getId().toString(),
                        saved.getPartnerId().toString(),
                        saved.getPrice(),
                        saved.getQuantityAvailable(),
                        saved.getPickupWindowStart(),
                        saved.getPickupWindowEnd(),
                        saved.getCreatedAt(),
                        saved.getTitle(),
                        saved.getPartnerNameDenorm()
                ),
                "BOX_CREATED"
        );
        return saved;
    }

    public Box update(UUID partnerId, UUID id, BoxDtos.UpdateBoxRequest req) {
        Box b = ownedBy(partnerId, id);
        BigDecimal oldPrice = b.getPrice();
        int oldQty = b.getQuantityAvailable();
        BoxStatus oldStatus = b.getStatus();
        if (req.title() != null) b.setTitle(req.title());
        // Пустая строка — явная очистка описания (null значит «не менять»).
        if (req.description() != null) b.setDescription(req.description().isBlank() ? null : req.description());
        if (req.price() != null) b.setPrice(req.price());
        if (req.quantity() != null) b.setQuantityAvailable(req.quantity());
        if (req.pickupWindowStart() != null) b.setPickupWindowStart(req.pickupWindowStart());
        if (req.pickupWindowEnd() != null) {
            b.setPickupWindowEnd(pickupEndUntilClosing(b.getPartnerId(), b.getPickupWindowStart(), req.pickupWindowEnd()));
        }
        if (req.discountPercent() != null) b.setDiscountPercent(req.discountPercent());
        if (req.imageUrl() != null) b.setImageUrl(req.imageUrl());
        if (req.imageUrls() != null) b.setImageUrls(req.imageUrls());
        // Все фото удалены: пустой список без imageUrl. Иначе старая обложка
        // оставалась в image_url и getImageUrls() возвращал её снова.
        if (req.imageUrls() != null && req.imageUrls().isEmpty() && req.imageUrl() == null) {
            b.setImageUrl(null);
        }
        if (req.foodCategories() != null) b.setFoodCategories(req.foodCategories());
        if (req.dietaryTags() != null) b.setDietaryTags(req.dietaryTags());
        if (req.pricingMode() != null) b.setPricingMode(req.pricingMode());
        if (req.originalPrice() != null) {
            b.setOriginalPrice(req.originalPrice().signum() > 0 ? req.originalPrice() : null);
        }
        // Состав приходит целиком: заменить проще, чем сверять построчно,
        // а bulk-правок состава у партнёра не бывает.
        if (req.items() != null) {
            b.clearItems();
            for (BoxDtos.BoxItemRequest it : req.items()) {
                b.addItem(snapshotItem(it));
            }
        }
        if (b.getPricingMode() == PricingMode.PERCENTAGE) {
            b.setPrice(computePercentagePrice(b));
        }
        // Партнёрские клиенты эти поля не шлют — их правки по-прежнему не проверяем.
        if (req.originalPrice() != null || req.pricingMode() != null) requireOriginalNotBelowPrice(b);
        history.priceChanged(b, oldPrice, b.getPrice());
        history.quantityChanged(b, oldQty, b.getQuantityAvailable());
        history.statusChanged(b, oldStatus, b.getStatus());
        return b;
    }

    /**
     * A malformed line must be reported to the caller, never allowed to reach
     * the non-null database columns as an opaque SQL 500.
     */
    private static BoxItem snapshotItem(BoxDtos.BoxItemRequest item) {
        if (item.nameSnapshot() == null || item.nameSnapshot().isBlank()
                || item.priceSnapshot() == null) {
            throw new FoodSaveException("BAD_REQUEST",
                    "Each box item must include nameSnapshot and priceSnapshot");
        }
        return new BoxItem(item.menuItemId(), item.nameSnapshot().trim(),
                item.priceSnapshot(), item.quantity());
    }

    public Box patchQuantity(UUID partnerId, UUID id, int quantity) {
        Box b = ownedBy(partnerId, id);
        int oldQty = b.getQuantityAvailable();
        BoxStatus oldStatus = b.getStatus();
        b.setQuantityAvailable(quantity);
        history.quantityChanged(b, oldQty, b.getQuantityAvailable());
        history.statusChanged(b, oldStatus, b.getStatus());
        return b;
    }

    public Box hide(UUID partnerId, UUID id) {
        Box b = ownedBy(partnerId, id);
        BoxStatus oldStatus = b.getStatus();
        b.hide();
        history.statusChanged(b, oldStatus, b.getStatus());
        return b;
    }

    public Box show(UUID partnerId, UUID id) {
        Box b = ownedBy(partnerId, id);
        BoxStatus oldStatus = b.getStatus();
        b.show();
        history.statusChanged(b, oldStatus, b.getStatus());
        return b;
    }

    public int hideAllByPartner(UUID partnerId) {
        List<Box> list = boxes.findByPartnerIdAndStatusNot(partnerId, BoxStatus.ARCHIVED);
        int count = 0;
        for (Box b : list) {
            if (!b.isHidden()) {
                BoxStatus oldStatus = b.getStatus();
                b.hide();
                history.statusChanged(b, oldStatus, b.getStatus());
                count++;
            }
        }
        if (count > 0) {
            boxes.saveAll(list);
            log.info("Hidden {} boxes for closed partner {}", count, partnerId);
        }
        return count;
    }

    public int showAllByPartner(UUID partnerId) {
        List<Box> list = boxes.findByPartnerIdAndStatusNot(partnerId, BoxStatus.ARCHIVED);
        int count = 0;
        for (Box b : list) {
            if (b.isHidden()) {
                BoxStatus oldStatus = b.getStatus();
                b.show();
                history.statusChanged(b, oldStatus, b.getStatus());
                count++;
            }
        }
        if (count > 0) {
            boxes.saveAll(list);
            log.info("Restored {} boxes for re-opened partner {}", count, partnerId);
        }
        return count;
    }

    public void delete(UUID partnerId, UUID id) {
        Box b = ownedBy(partnerId, id);
        // Есть активные резервации — удалять нельзя. Раньше грузились все резервации базы.
        if (reservations.existsByBoxIdAndStatus(id, BoxReservation.Status.ACTIVE)) {
            throw new ConflictException("Box has active reservations");
        }
        boxes.delete(b);
    }

    /**
     * Атомарная резервация. Использует pessimistic lock на строке Box.
     * Идемпотентна по (boxId, orderId) — повторный вызов с тем же orderId не списывает повторно.
     */
    public ReserveResult reserve(UUID boxId, UUID orderId, int quantity) {
        if (quantity <= 0) return new ReserveResult(false, 0, "quantity must be > 0");

        // Идемпотентность: повторный вызов с тем же orderId — no-op
        var existing = reservations.findByBoxIdAndOrderId(boxId, orderId);
        if (existing.isPresent() && existing.get().getStatus() == BoxReservation.Status.ACTIVE) {
            Box b = byId(boxId);
            return new ReserveResult(true, b.getQuantityAvailable(), null);
        }

        // Distributed lock на box:{boxId}. Lease > timeout транзакции, чтобы не было
        // ситуации, когда лок снимается до commit'a.
        RLock lock = redisson.getLock("box:" + boxId);
        boolean acquired;
        try {
            acquired = lock.tryLock(LOCK_WAIT_MS, LOCK_LEASE_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return new ReserveResult(false, 0, "Interrupted while acquiring lock");
        }
        if (!acquired) {
            return new ReserveResult(false, 0, "Could not acquire lock; try again");
        }

        try {
            // Second-check внутри лока — кто-то мог зарезервировать тот же orderId, пока мы ждали
            var existingAfterLock = reservations.findByBoxIdAndOrderId(boxId, orderId);
            if (existingAfterLock.isPresent() && existingAfterLock.get().getStatus() == BoxReservation.Status.ACTIVE) {
                Box b = byId(boxId);
                return new ReserveResult(true, b.getQuantityAvailable(), null);
            }

            Box b = boxes.findByIdForUpdate(boxId)
                    .orElseThrow(() -> new NotFoundException("Box", boxId.toString()));
            int oldQuantity = b.getQuantityAvailable();
            BoxStatus oldStatus = b.getStatus();

            if (!visibility.isVisibleToCustomer(boxId)) {
                return new ReserveResult(false, b.getQuantityAvailable(), "Box is no longer available");
            }
            if (b.getQuantityAvailable() < quantity) {
                return new ReserveResult(false, b.getQuantityAvailable(), "Insufficient stock");
            }
            b.decrementQuantity(quantity);
            reservations.save(new BoxReservation(boxId, orderId, quantity));
            String reason = "ORDER_RESERVATION:" + orderId;
            history.quantityChanged(b, oldQuantity, b.getQuantityAvailable(), reason);
            history.statusChanged(b, oldStatus, b.getStatus(), reason);
            if (oldQuantity > 0 && b.getQuantityAvailable() <= 0) publishSoldOut(b);
            return new ReserveResult(true, b.getQuantityAvailable(), null);
        } finally {
            try {
                if (lock.isHeldByCurrentThread()) lock.unlock();
            } catch (Exception e) {
                log.warn("lock release failed for box {}: {}", boxId, e.getMessage());
            }
        }
    }

    public boolean release(UUID boxId, UUID orderId, int quantity) {
        // Сначала блокируем бокс, потом читаем бронь: заказ отменяют из нескольких мест
        // (покупатель, таймаут, партнёр), и раньше две отмены одновременно видели бронь
        // ACTIVE и обе возвращали остаток — боксов становилось больше, чем есть.
        Box b = boxes.findByIdForUpdate(boxId)
                .orElseThrow(() -> new NotFoundException("Box", boxId.toString()));
        var resOpt = reservations.findByBoxIdAndOrderId(boxId, orderId);
        if (resOpt.isEmpty()) return false;
        BoxReservation r = resOpt.get();
        if (r.getStatus() != BoxReservation.Status.ACTIVE) return false;

        int oldQuantity = b.getQuantityAvailable();
        BoxStatus oldStatus = b.getStatus();
        // Возвращаем ровно столько, сколько было забронировано, а не сколько прислал вызывающий.
        b.incrementQuantity(r.getQuantity());
        r.release();
        String reason = "ORDER_RELEASE:" + orderId;
        history.quantityChanged(b, oldQuantity, b.getQuantityAvailable(), reason);
        history.statusChanged(b, oldStatus, b.getStatus(), reason);
        return true;
    }

    private Box ownedBy(UUID partnerId, UUID id) {
        Box b = byId(id);
        if (!b.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Box belongs to another partner");
        }
        return b;
    }

    private static List<Box> initializeItems(List<Box> boxes) {
        boxes.forEach(box -> box.getItems().size());
        return boxes;
    }

    /**
     * База скидки — явная цена без скидки (её задаёт админ), иначе сумма состава,
     * как и раньше у партнёрских боксов.
     */
    private static BigDecimal computePercentagePrice(Box b) {
        BigDecimal sum = b.getOriginalPrice() != null ? b.getOriginalPrice() : b.getItems().stream()
                .map(i -> i.getPriceSnapshot().multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal discount = b.getDiscountPercent() == null ? BigDecimal.ZERO : b.getDiscountPercent();
        BigDecimal factor = BigDecimal.ONE.subtract(discount.divide(BigDecimal.valueOf(100)));
        return sum.multiply(factor).setScale(2, RoundingMode.HALF_UP);
    }

    /** Зачёркнутая цена ниже цены продажи — «скидка» с минусом в карточке; так не сохраняем. */
    private static void requireOriginalNotBelowPrice(Box b) {
        if (b.getOriginalPrice() != null && b.getPrice() != null
                && b.getOriginalPrice().compareTo(b.getPrice()) < 0) {
            throw new FoodSaveException("BAD_REQUEST", "originalPrice must not be lower than price");
        }
    }

    public record ReserveResult(boolean success, int remainingQuantity, String error) {}

    /** «Бокс распродан» заведению — после коммита, чтобы откат брони не дал ложный пуш. */
    private void publishSoldOut(Box b) {
        java.util.Map<String, String> payload = new java.util.HashMap<>();
        payload.put("boxId", b.getId().toString());
        payload.put("partnerId", b.getPartnerId().toString());
        payload.put("title", b.getTitle() == null ? "" : b.getTitle());
        Runnable run = () -> {
            try {
                events.publish(RabbitExchanges.BOX_EVENTS, RabbitExchanges.Routing.BOX_SOLD_OUT, payload, "BOX_SOLD_OUT");
            } catch (Exception e) {
                log.warn("publish box.sold.out for {} failed: {}", b.getId(), e.getMessage());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { run.run(); }
                    });
        } else {
            run.run();
        }
    }
}
