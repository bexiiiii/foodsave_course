package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.BoxListing;
import kz.foodsave.analyticsservice.domain.BoxListingRepository;
import kz.foodsave.analyticsservice.domain.HourBucket;
import kz.foodsave.analyticsservice.domain.HourCount;
import kz.foodsave.analyticsservice.domain.OrderFact;
import kz.foodsave.analyticsservice.domain.OrderFactRepository;
import kz.foodsave.analyticsservice.domain.PartnerStats;
import kz.foodsave.analyticsservice.domain.PlatformStats;
import kz.foodsave.analyticsservice.domain.TopBox;
import kz.foodsave.analyticsservice.domain.TopPartner;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@Service
public class AnalyticsService {

    private final OrderFactRepository orders;
    private final BoxListingRepository listings;
    private final PartnerRankRepository partnerRank;
    private final ClientEventService clientEvents;

    public AnalyticsService(OrderFactRepository orders,
                            BoxListingRepository listings,
                            PartnerRankRepository partnerRank,
                            ClientEventService clientEvents) {
        this.orders = orders;
        this.listings = listings;
        this.partnerRank = partnerRank;
        this.clientEvents = clientEvents;
    }

    @Transactional
    public void onOrderCreated(UUID orderId, UUID partnerId, UUID customerId, UUID boxId,
                               int quantity, BigDecimal total, BigDecimal partnerAmt,
                               BigDecimal platformAmt, Instant createdAt, String checkoutId) {
        if (orders.existsById(orderId)) return; // идемпотентность
        orders.save(new OrderFact(orderId, partnerId, customerId, boxId, quantity,
                total, partnerAmt, platformAmt, "PENDING", createdAt, checkoutId));
    }

    @Transactional
    public void onOrderStatusChanged(UUID orderId, String newStatus) {
        orders.findById(orderId).ifPresent(f -> {
            f.updateStatus(newStatus, "COMPLETED".equals(newStatus) ? Instant.now() : null);
            if ("COMPLETED".equals(newStatus)) {
                // Fulfilment is a server business fact, never a client claim.
                UUID eventId = UUID.nameUUIDFromBytes(("order-fulfilled:" + orderId)
                        .getBytes(StandardCharsets.UTF_8));
                clientEvents.ingest(f.getCustomerId(), List.of(new ClientEventService.Incoming(
                        eventId, "ORDER_FULFILLED", "order", orderId,
                        "order-service", null, null, "server:" + orderId, Instant.now(),
                        null, "server", null, (short) 1, "pickup_confirmation",
                        null, f.getCheckoutId(), null, null, null,
                        java.util.Map.of("order_status", "COMPLETED"))));
            }
        });
    }

    @Transactional
    public void onBoxCreated(UUID boxId, UUID partnerId, BigDecimal price, int quantity,
                             Instant pickupStart, Instant pickupEnd, Instant createdAt) {
        if (listings.existsById(boxId)) return; // идемпотентность
        listings.save(new BoxListing(boxId, partnerId, price, quantity,
                pickupStart, pickupEnd, createdAt));
    }

    // ────────────────────────── базовые сводки ──────────────────────────
    // Строковый period=7d — скользящее окно до текущего момента (партнёрский кабинет,
    // gRPC); админка может прислать окно из дат — см. AnalyticsWindow.

    @Transactional(readOnly = true)
    public PartnerStats partnerStats(UUID partnerId, String period) {
        return partnerStats(partnerId, AnalyticsWindow.ofPeriod(period));
    }

    @Transactional(readOnly = true)
    public PartnerStats partnerStats(UUID partnerId, AnalyticsWindow w) {
        PartnerStats s = orders.partnerStatsBetween(partnerId, w.from(), w.to());
        return s != null ? s : new PartnerStats(0, BigDecimal.ZERO, 0, BigDecimal.ZERO);
    }

    @Transactional(readOnly = true)
    public java.util.List<kz.foodsave.analyticsservice.domain.DayPoint> partnerDaily(
            UUID partnerId, String period, java.time.ZoneId zone) {
        return partnerDaily(partnerId, AnalyticsWindow.ofPeriod(period), zone);
    }

    /**
     * Ряд для графика: по одной точке на день периода, включая дни без заказов.
     * partnerId == null — по всей платформе (главная админки). Для окна из дат —
     * ровно дни from..to, для скользящего — от дня начала окна до сегодня в zone.
     */
    @Transactional(readOnly = true)
    public java.util.List<kz.foodsave.analyticsservice.domain.DayPoint> partnerDaily(
            UUID partnerId, AnalyticsWindow w, java.time.ZoneId zone) {
        var rows = partnerId == null
                ? orders.platformDailyBetween(w.from(), w.to(), zone.getId())
                : orders.partnerDailyBetween(partnerId, w.from(), w.to(), zone.getId());
        java.util.Map<java.time.LocalDate, kz.foodsave.analyticsservice.domain.DayPoint> byDay =
                new java.util.HashMap<>();
        for (var r : rows) {
            java.time.LocalDate day = r.getDay();
            byDay.put(day, new kz.foodsave.analyticsservice.domain.DayPoint(day, r.getOrders(), r.getGmv()));
        }
        java.time.LocalDate start = w.dated() ? w.firstDay() : java.time.LocalDate.ofInstant(w.from(), zone);
        java.time.LocalDate end = w.dated() ? w.lastDay() : java.time.LocalDate.ofInstant(w.to(), zone);
        java.util.List<kz.foodsave.analyticsservice.domain.DayPoint> series = new java.util.ArrayList<>();
        for (java.time.LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            series.add(byDay.getOrDefault(d,
                    new kz.foodsave.analyticsservice.domain.DayPoint(d, 0, java.math.BigDecimal.ZERO)));
        }
        return series;
    }

    @Transactional(readOnly = true)
    public PlatformStats platformStats(String period) {
        return platformStats(AnalyticsWindow.ofPeriod(period));
    }

    @Transactional(readOnly = true)
    public PlatformStats platformStats(AnalyticsWindow w) {
        PlatformStats s = orders.platformStatsBetween(w.from(), w.to());
        return s != null ? s : new PlatformStats(0, 0, 0, BigDecimal.ZERO, 0);
    }

    // ────────────────────────── глубокая аналитика ──────────────────────────

    /** Топ-боксы по числу заказов; partnerId=null — глобальный. */
    @Transactional(readOnly = true)
    public List<TopBox> topBoxes(UUID partnerId, String period, int limit) {
        return topBoxes(partnerId, AnalyticsWindow.ofPeriod(period), limit);
    }

    @Transactional(readOnly = true)
    public List<TopBox> topBoxes(UUID partnerId, AnalyticsWindow w, int limit) {
        return orders.topBoxes(partnerId, w.from(), w.to(),
                PageRequest.of(0, Math.min(Math.max(limit, 1), 100)));
    }

    /** Топ-партнёры из materialized view (быстро). */
    @Transactional(readOnly = true)
    public List<TopPartner> topPartners(String orderBy, int limit) {
        int n = Math.min(Math.max(limit, 1), 100);
        return "orders".equalsIgnoreCase(orderBy)
                ? partnerRank.topByOrders(n)
                : partnerRank.topByGmv(n);
    }

    /** 7×24 матрица: count заказов по дню недели и часу. partnerId=null — глобально. */
    @Transactional(readOnly = true)
    public List<HourBucket> orderHeatmap(UUID partnerId, String period) {
        return orderHeatmap(partnerId, AnalyticsWindow.ofPeriod(period));
    }

    @Transactional(readOnly = true)
    public List<HourBucket> orderHeatmap(UUID partnerId, AnalyticsWindow w) {
        return orders.orderHeatmap(partnerId, w.from(), w.to());
    }

    /** Heatmap времени публикации боксов (когда партнёры выкладывают). */
    @Transactional(readOnly = true)
    public List<HourBucket> listingHeatmap(UUID partnerId, String period) {
        return listingHeatmap(partnerId, AnalyticsWindow.ofPeriod(period));
    }

    @Transactional(readOnly = true)
    public List<HourBucket> listingHeatmap(UUID partnerId, AnalyticsWindow w) {
        return listings.listingHeatmap(partnerId, w.from(), w.to());
    }

    /** Топ часов покупок по убыванию count. */
    @Transactional(readOnly = true)
    public List<HourCount> peakHours(UUID partnerId, String period) {
        return peakHours(partnerId, AnalyticsWindow.ofPeriod(period));
    }

    @Transactional(readOnly = true)
    public List<HourCount> peakHours(UUID partnerId, AnalyticsWindow w) {
        return orders.peakHours(partnerId, w.from(), w.to());
    }

    /** Refresh materialized view — вызывается раз в N минут scheduler'ом. */
    @Transactional
    public void refreshPartnerRank() {
        partnerRank.refresh();
    }
}
