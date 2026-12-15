package kz.foodsave.analyticsservice.application;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Находит поводы для маркетинговых пушей и сообщает notification-service
 * (notification.events, customer.marketing.trigger). Здесь только «повод наступил»;
 * что бокс ещё в продаже, настройки человека, лимит частоты и «не слать дважды» —
 * на стороне notification-service, поэтому окна здесь с запасом и перекрываются:
 * пропущенный запуск или срезанный лимитом пуш получает ещё одну попытку.
 */
@Component
public class MarketingTriggerJob {

    private static final Logger log = LoggerFactory.getLogger(MarketingTriggerJob.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    public static final String ROUTING = "customer.marketing.trigger";

    /** Корзина считается брошенной через 20 минут; старше 35 минут уже не напоминаем. */
    static final Duration CART_MIN_AGE = Duration.ofMinutes(20);
    static final Duration CART_MAX_AGE = Duration.ofMinutes(35);
    /** Отзыв просим через час после выдачи (окно до полутора часов). */
    static final Duration REVIEW_MIN_AGE = Duration.ofMinutes(60);
    static final Duration REVIEW_MAX_AGE = Duration.ofMinutes(90);
    /** «Повторить заказ» — на второй-третий день после выдачи. */
    static final Duration REORDER_MIN_AGE = Duration.ofHours(48);
    static final Duration REORDER_MAX_AGE = Duration.ofHours(72);
    /** Привычный час ищем по заказам за 90 дней, минимум три заказа. */
    static final Duration HABIT_HISTORY = Duration.ofDays(90);
    static final int HABIT_MIN_ORDERS = 3;

    private final MarketingTriggerRepository repo;
    private final RabbitTemplate rabbit;
    private final boolean enabled;

    public MarketingTriggerJob(MarketingTriggerRepository repo, RabbitTemplate rabbit,
                               @Value("${foodsave.marketing-triggers.enabled:true}") boolean enabled) {
        this.repo = repo;
        this.rabbit = rabbit;
        this.enabled = enabled;
    }

    /** Брошенная корзина: каждые 5 минут. */
    @Scheduled(cron = "${foodsave.marketing-triggers.cart-cron:0 */5 * * * *}", zone = "Asia/Almaty")
    public void abandonedCarts() {
        if (!enabled) return;
        Instant now = Instant.now();
        List<MarketingTriggerRepository.Cart> carts =
                repo.abandonedCarts(now.minus(CART_MAX_AGE), now.minus(CART_MIN_AGE));
        for (var c : carts) publish("CART_ABANDONED", c.customerId(), c.boxId(), null, null);
        if (!carts.isEmpty()) log.info("marketing triggers: abandoned carts={}", carts.size());
    }

    /** Просьба об отзыве: каждые 10 минут. */
    @Scheduled(cron = "${foodsave.marketing-triggers.review-cron:30 */10 * * * *}", zone = "Asia/Almaty")
    public void reviewRequests() {
        if (!enabled) return;
        Instant now = Instant.now();
        List<MarketingTriggerRepository.PastOrder> orders =
                repo.completedBetween(now.minus(REVIEW_MAX_AGE), now.minus(REVIEW_MIN_AGE));
        for (var o : orders) publish("REVIEW_REQUEST", o.customerId(), o.boxId(), o.partnerId(), o.orderId());
        if (!orders.isEmpty()) log.info("marketing triggers: review requests={}", orders.size());
    }

    /** «Повторить заказ»: раз в час днём — пока у заведения не появится бокс. */
    @Scheduled(cron = "${foodsave.marketing-triggers.reorder-cron:0 20 10-19 * * *}", zone = "Asia/Almaty")
    public void reorders() {
        if (!enabled) return;
        Instant now = Instant.now();
        List<MarketingTriggerRepository.PastOrder> orders =
                repo.completedWithoutRepeat(now.minus(REORDER_MAX_AGE), now.minus(REORDER_MIN_AGE));
        for (var o : orders) publish("REORDER", o.customerId(), o.boxId(), o.partnerId(), o.orderId());
        log.info("marketing triggers: reorder candidates={}", orders.size());
    }

    /**
     * Подборка к привычному часу: в HH:15 — тем, кто обычно заказывает в (HH+1)-м часу,
     * то есть за 45 минут до привычного времени.
     */
    @Scheduled(cron = "${foodsave.marketing-triggers.habit-cron:0 15 9-19 * * *}", zone = "Asia/Almaty")
    public void habitHour() {
        if (!enabled) return;
        int habitHour = habitHourFor(ZonedDateTime.now(KZ));
        List<UUID> customers = repo.customersWithHabitHour(habitHour, Instant.now().minus(HABIT_HISTORY),
                HABIT_MIN_ORDERS);
        for (UUID c : customers) publish("HABIT_HOUR", c, null, null, null);
        log.info("marketing triggers: habit hour={} customers={}", habitHour, customers.size());
    }

    /** Для какого привычного часа шлём подборку сейчас: следующий час. */
    static int habitHourFor(ZonedDateTime now) {
        return (now.getHour() + 1) % 24;
    }

    private void publish(String type, UUID customerId, UUID boxId, UUID partnerId, UUID orderId) {
        rabbit.convertAndSend(RabbitExchanges.NOTIFICATION_EVENTS, ROUTING,
                FoodSaveEvent.of("CUSTOMER_MARKETING_TRIGGER", payload(type, customerId, boxId, partnerId, orderId)));
    }

    static Map<String, Object> payload(String type, UUID customerId, UUID boxId, UUID partnerId, UUID orderId) {
        Map<String, Object> p = new HashMap<>();
        p.put("type", type);
        p.put("customerId", customerId.toString());
        if (boxId != null) p.put("boxId", boxId.toString());
        if (partnerId != null) p.put("partnerId", partnerId.toString());
        if (orderId != null) p.put("orderId", orderId.toString());
        return p;
    }
}
