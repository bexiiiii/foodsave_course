package kz.foodsave.orderservice.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Снимает бронь с боксов, за которые так и не заплатили.
 *
 * <p>Без этого один брошенный экран оплаты держал бы бокс зарезервированным
 * до конца окна выдачи, и его не смог бы купить никто другой.</p>
 */
@Component
public class UnpaidOrderSweeper {

    private static final Logger log = LoggerFactory.getLogger(UnpaidOrderSweeper.class);

    private final OrderService orders;
    private final Duration ttl;

    public UnpaidOrderSweeper(OrderService orders,
                              @Value("${foodsave.order.payment-ttl:15m}") Duration ttl) {
        this.orders = orders;
        this.ttl = ttl;
    }

    @Scheduled(fixedDelayString = "${foodsave.order.payment-sweep-interval-ms:60000}")
    public void sweep() {
        try {
            int n = orders.expireUnpaid(ttl);
            if (n > 0) log.info("expired {} unpaid orders older than {}", n, ttl);
        } catch (Exception e) {
            log.warn("unpaid order sweep failed: {}", e.getMessage());
        }
    }

    /** Отдельный ритм: окна выдачи не такие короткие, как окно оплаты — раз в 5 минут достаточно. */
    @Scheduled(fixedDelayString = "${foodsave.order.no-show-sweep-interval-ms:300000}")
    public void sweepNoShows() {
        try {
            int n = orders.markNoShows();
            if (n > 0) log.info("marked {} orders as NO_SHOW", n);
        } catch (Exception e) {
            log.warn("no-show sweep failed: {}", e.getMessage());
        }
    }
}
