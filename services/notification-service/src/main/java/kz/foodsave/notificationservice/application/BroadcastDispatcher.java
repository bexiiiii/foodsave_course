package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.Broadcast;
import kz.foodsave.notificationservice.domain.Repos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/** Отправляет запланированные рассылки, у которых наступило время. */
@Component
public class BroadcastDispatcher {

    private static final Logger log = LoggerFactory.getLogger(BroadcastDispatcher.class);

    private final Repos.BroadcastRepo broadcasts;
    private final BroadcastService service;

    public BroadcastDispatcher(Repos.BroadcastRepo broadcasts, BroadcastService service) {
        this.broadcasts = broadcasts;
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${foodsave.notification.broadcast.poll-ms:30000}")
    public void tick() {
        List<Broadcast> due = broadcasts.findByStatusAndScheduledAtLessThanEqual(
                Broadcast.Status.SCHEDULED.name(), Instant.now());
        for (Broadcast b : due) {
            try {
                service.dispatch(b.getId());
            } catch (Exception e) {
                log.warn("broadcast {} dispatch error: {}", b.getId(), e.getMessage());
            }
        }
    }
}
