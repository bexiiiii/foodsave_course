package kz.foodsave.posservice.application;

import kz.foodsave.posservice.adapter.IPosAdapter;
import kz.foodsave.posservice.adapter.PosCategory;
import kz.foodsave.posservice.adapter.PosException;
import kz.foodsave.posservice.adapter.PosMenuItem;
import kz.foodsave.posservice.domain.PosCredentials;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import kz.foodsave.posservice.domain.PosItemSnapshot;
import kz.foodsave.posservice.domain.PosItemSnapshotRepository;
import kz.foodsave.posservice.domain.SyncRun;
import kz.foodsave.posservice.domain.SyncRunRepository;
import kz.foodsave.shared.domain.event.pos.PosCategorySyncedEvent;
import kz.foodsave.shared.domain.event.pos.PosMenuItemSyncedEvent;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PosSyncService {

    private static final Logger log = LoggerFactory.getLogger(PosSyncService.class);

    private final PosCredentialsRepository creds;
    private final SyncRunRepository runs;
    private final EventPublisher events;
    private final Map<String, IPosAdapter> adapters;
    private final PosItemSnapshotRepository snapshots;
    private final StringRedisTemplate redis;

    private static final String LOCK_PREFIX = "pos:sync:lock:";
    private static final Duration LOCK_TTL = Duration.ofMinutes(10);
    private static final Duration FULL_SYNC_EVERY = Duration.ofHours(24);

    public PosSyncService(PosCredentialsRepository creds,
                          SyncRunRepository runs,
                          EventPublisher events,
                          List<IPosAdapter> adapterList,
                          PosItemSnapshotRepository snapshots,
                          StringRedisTemplate redis) {
        this.creds = creds;
        this.runs = runs;
        this.events = events;
        this.snapshots = snapshots;
        this.redis = redis;
        Map<String, IPosAdapter> map = new HashMap<>();
        for (IPosAdapter a : adapterList) map.put(a.getName().toLowerCase(), a);
        this.adapters = map;
    }

    public List<String> adapterNames() {
        return adapters.keySet().stream().sorted().toList();
    }

    public boolean testConnection(String adapterName, String credentialsJson) {
        IPosAdapter adapter = adapter(adapterName);
        return adapter.testConnection(credentialsJson);
    }

    /** Авторизуется в кассе; при неудаче бросает {@link PosException} с причиной по-русски. */
    public void verifyConnection(String adapterName, String credentialsJson) {
        adapter(adapterName).verifyConnection(credentialsJson);
    }

    /** Кнопка «Синхронизировать сейчас»: полная выгрузка всех позиций. */
    @Transactional
    public SyncResult syncMenu(UUID partnerId) {
        return syncMenu(partnerId, Trigger.MANUAL);
    }

    /**
     * Синхронизация меню, категорий, цен, остатков и стоп-листа из кассы.
     *
     * <p>Идемпотентно: menu-service делает upsert по externalId. Инкрементально: по
     * отпечатку полей в {@code pos.item_snapshots} шлём только изменившиеся позиции;
     * полная выгрузка — по кнопке, при первом запуске и раз в сутки (на случай потерянных
     * событий). Позиция, пропавшая из кассы, уходит в меню скрытой с нулевым остатком.
     * Ручные правки (lockedFields) menu-service по-прежнему не перезаписывает.</p>
     *
     * <p>Одновременно у заведения идёт не больше одной синхронизации (замок в Redis).
     * Итог пишется в историю и в карточку подключения: при ошибке следующая попытка —
     * через 1, 2, 4… минут, но не позже обычного интервала.</p>
     */
    @Transactional
    public SyncResult syncMenu(UUID partnerId, Trigger trigger) {
        PosCredentials c = creds.findById(partnerId)
                .orElseThrow(() -> new NotFoundException("PosCredentials", partnerId.toString()));
        if (!c.isActive() || c.isDeleted()) {
            return new SyncResult(0, 0, 0, "Касса отключена");
        }
        String lockKey = LOCK_PREFIX + partnerId;
        if (!lock(lockKey)) {
            return new SyncResult(0, 0, 0, "Синхронизация уже идёт");
        }
        try {
            return run(c, trigger);
        } finally {
            unlock(lockKey);
        }
    }

    private SyncResult run(PosCredentials c, Trigger trigger) {
        UUID partnerId = c.getPartnerId();
        IPosAdapter adapter = adapter(c.getAdapterName());
        SyncRun run = runs.save(new SyncRun(partnerId, adapter.getName(), trigger.name()));
        Instant now = Instant.now();
        boolean full = trigger == Trigger.MANUAL || c.getLastFullSyncAt() == null
                || c.getLastFullSyncAt().isBefore(now.minus(FULL_SYNC_EVERY));

        int categoriesSynced = 0;
        int synced = 0, failed = 0, unchanged = 0, removed = 0;
        try {
            // 1. Категории — до позиций, чтобы listener знал FK
            try {
                List<PosCategory> categories = adapter.fetchCategories(c.getCredentials());
                for (PosCategory cat : categories) {
                    try {
                        events.publish(
                                RabbitExchanges.POS_EVENTS,
                                RabbitExchanges.Routing.POS_CATEGORY_SYNCED,
                                new PosCategorySyncedEvent(
                                        partnerId, adapter.getName(),
                                        cat.externalId(), cat.parentExternalId(),
                                        cat.name(), cat.sortOrder(), cat.hidden()),
                                "POS_CATEGORY_SYNCED"
                        );
                        categoriesSynced++;
                    } catch (Exception e) {
                        log.warn("Failed to publish category {} for partner {}: {}",
                                cat.externalId(), partnerId, e.getMessage());
                    }
                }
            } catch (Exception e) {
                // Не валим весь sync если адаптер не поддерживает категории
                log.debug("fetchCategories skipped for {}: {}", adapter.getName(), e.getMessage());
            }

            // 2. Позиции (цены, остатки и стоп-лист адаптер уже свёл в stockQuantity/hidden)
            List<PosMenuItem> items = adapter.fetchMenu(c.getCredentials());
            Map<String, PosItemSnapshot> known = new HashMap<>();
            for (PosItemSnapshot sn : snapshots.findByPartnerId(partnerId)) known.put(sn.getExternalId(), sn);
            Set<String> seen = new HashSet<>();
            for (PosMenuItem item : items) {
                if (item.externalId() == null || item.externalId().isBlank()) continue;
                seen.add(item.externalId());
                String print = fingerprint(item);
                PosItemSnapshot sn = known.get(item.externalId());
                if (!full && sn != null && !sn.isRemoved() && print.equals(sn.getFingerprint())) {
                    unchanged++;
                    continue;
                }
                try {
                    publishItem(partnerId, adapter.getName(), item);
                    if (sn == null) sn = new PosItemSnapshot(partnerId, item.externalId());
                    sn.record(print, item.name(), item.price(), item.categoryExternalId());
                    snapshots.save(sn);
                    synced++;
                } catch (Exception e) {
                    log.warn("Failed to publish item {} for partner {}: {}",
                            item.externalId(), partnerId, e.getMessage());
                    failed++;
                }
            }
            // 3. Пропавшие из кассы — скрываем в меню (строку снимка не удаляем)
            for (PosItemSnapshot sn : known.values()) {
                if (sn.isRemoved() || seen.contains(sn.getExternalId())) continue;
                try {
                    publishItem(partnerId, adapter.getName(), new PosMenuItem(sn.getExternalId(), sn.getCategoryExternalId(),
                            sn.getName(), null, sn.getPrice(), 0, null, 0, 0, true, List.of()));
                    sn.markRemoved();
                    snapshots.save(sn);
                    removed++;
                } catch (Exception e) {
                    log.warn("Failed to hide removed item {} for partner {}: {}",
                            sn.getExternalId(), partnerId, e.getMessage());
                    failed++;
                }
            }
            run.counts(categoriesSynced, unchanged, removed);
            run.complete(synced, failed);
            runs.save(run);
            c.syncSucceeded(Instant.now(), full);
            creds.save(c);
            return new SyncResult(synced, failed, categoriesSynced, null);
        } catch (RuntimeException e) {
            PosException pe = kz.foodsave.posservice.adapter.PosHttp.translate(e, "Касса не приняла ключи доступа");
            log.warn("POS sync failed for partner {}: {}", partnerId, pe.getMessage());
            run.counts(categoriesSynced, unchanged, removed);
            run.fail(pe.getMessage());
            runs.save(run);
            c.syncFailed(Instant.now(), pe.getMessage());
            creds.save(c);
            // Во «Входящие» админки (повторы за несколько часов notification-service схлопывает).
            try {
                Map<String, String> payload = new HashMap<>();
                payload.put("partnerId", partnerId.toString());
                payload.put("adapter", adapter.getName());
                payload.put("error", pe.getMessage() == null ? "" : pe.getMessage());
                events.publish(RabbitExchanges.POS_EVENTS, RabbitExchanges.Routing.POS_SYNC_FAILED,
                        payload, "POS_SYNC_FAILED");
            } catch (Exception ex) {
                log.warn("publish pos.sync.failed for partner {} failed: {}", partnerId, ex.getMessage());
            }
            return new SyncResult(0, 0, categoriesSynced, pe.getMessage());
        }
    }

    private void publishItem(UUID partnerId, String adapterName, PosMenuItem item) {
        events.publish(
                RabbitExchanges.POS_EVENTS,
                RabbitExchanges.Routing.POS_MENU_ITEM_SYNCED,
                new PosMenuItemSyncedEvent(
                        partnerId, adapterName,
                        item.externalId(),
                        item.categoryExternalId(),
                        item.name(),
                        item.description(),
                        item.price(),
                        item.stockQuantity(),
                        item.imageUrl(),
                        item.weightGrams(),
                        item.caloriesKcal(),
                        item.hidden()),
                "POS_MENU_ITEM_SYNCED"
        );
    }

    /** Отпечаток всего, что уходит в меню: изменилось хоть одно поле — позицию шлём. */
    static String fingerprint(PosMenuItem i) {
        String raw = String.join("\u0001",
                String.valueOf(i.name()), String.valueOf(i.description()),
                i.price() == null ? "null" : i.price().stripTrailingZeros().toPlainString(),
                String.valueOf(i.stockQuantity()), String.valueOf(i.imageUrl()),
                String.valueOf(i.weightGrams()), String.valueOf(i.caloriesKcal()),
                String.valueOf(i.hidden()), String.valueOf(i.categoryExternalId()));
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean lock(String key) {
        if (redis == null) return true;
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, "1", LOCK_TTL));
        } catch (RuntimeException e) {
            // Без Redis синхронизацию не блокируем: upsert в меню идемпотентен.
            log.warn("POS sync lock unavailable: {}", e.getMessage());
            return true;
        }
    }

    private void unlock(String key) {
        if (redis == null) return;
        try {
            redis.delete(key);
        } catch (RuntimeException e) {
            log.debug("POS sync unlock failed: {}", e.getMessage());
        }
    }

    public enum Trigger { MANUAL, SCHEDULED, WEBHOOK }

    private IPosAdapter adapter(String name) {
        IPosAdapter a = adapters.get(name == null ? "" : name.toLowerCase());
        if (a == null) {
            throw new PosException("Unknown POS adapter: " + name);
        }
        return a;
    }

    public record SyncResult(int itemsSynced, int itemsFailed, int categoriesSynced, String errorMessage) {}
}
