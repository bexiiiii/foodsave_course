package kz.foodsave.posservice.application;

import kz.foodsave.posservice.domain.PosCredentials;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.List;

/**
 * Плановая синхронизация касс. Раз в минуту берёт заведения, у которых наступил
 * next_sync_at (по умолчанию каждые 10 минут, интервал — на заведение), и тянет меню.
 * Ошибка не останавливает очередь: следующая попытка у заведения — с нарастающей паузой.
 * Несколько экземпляров сервиса не синхронизируют одно заведение одновременно — замок в Redis.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "foodsave.pos.sync.scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class PosSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(PosSyncScheduler.class);

    private final PosCredentialsRepository creds;
    private final PosSyncService sync;
    private final int batch;

    public PosSyncScheduler(PosCredentialsRepository creds, PosSyncService sync,
                            @Value("${foodsave.pos.sync.batch:50}") int batch) {
        this.creds = creds;
        this.sync = sync;
        this.batch = batch;
    }

    @Scheduled(fixedDelayString = "${foodsave.pos.sync.tick-ms:60000}", initialDelayString = "${foodsave.pos.sync.initial-delay-ms:90000}")
    public void tick() {
        List<PosCredentials> due = creds.findDue(Instant.now(), PageRequest.of(0, batch));
        for (PosCredentials c : due) {
            try {
                sync.syncMenu(c.getPartnerId(), PosSyncService.Trigger.SCHEDULED);
            } catch (RuntimeException e) {
                // syncMenu сам пишет неудачу; сюда попадает только то, что случилось до запуска.
                log.warn("Scheduled POS sync failed for partner {}: {}", c.getPartnerId(), e.getMessage());
            }
        }
    }
}
