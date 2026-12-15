package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import kz.foodsave.partnerservice.application.PartnerService;
import kz.foodsave.partnerservice.domain.Partner;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Лёгкая карточка партнёра для UI: id+name+logo+rating+addressShort+cuisine.
 * Redis cache `partner:brief:{id}` TTL 5 мин.
 * TODO: invalidate по `partner.updated` event (Phase 3 — listener в partner-service).
 */
@RestController
@RequestMapping("/api/v1/partners")
@Tag(name = "Partner brief")
public class PartnerBriefController {

    private static final Duration CACHE_TTL = Duration.ofMinutes(1);
    private static final String KEY = "partner:brief:";

    private final PartnerService partners;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final kz.foodsave.partnerservice.domain.AvailabilityRepos.HoursRepo hoursRepo;
    private final kz.foodsave.partnerservice.application.OpenStatusService openStatus;

    public PartnerBriefController(PartnerService partners,
                                  StringRedisTemplate redis,
                                  ObjectMapper mapper,
                                  kz.foodsave.partnerservice.domain.AvailabilityRepos.HoursRepo hoursRepo,
                                  kz.foodsave.partnerservice.application.OpenStatusService openStatus) {
        this.partners = partners;
        this.redis = redis;
        this.mapper = mapper;
        this.hoursRepo = hoursRepo;
        this.openStatus = openStatus;
    }

    /**
     * Схлопывает недельное расписание в одну строку: подряд идущие дни с
     * одинаковым интервалом объединяются, поэтому «Пн-Вс: 09:00-24:00»
     * вместо семи одинаковых строк.
     */
    private static String summarize(List<kz.foodsave.partnerservice.domain.AvailabilityRepos.HoursRepo.HoursRow> hours) {
        if (hours.isEmpty()) return null;
        String[] names = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
        List<String> parts = new ArrayList<>();
        int i = 0;
        while (i < hours.size()) {
            var current = hours.get(i);
            if (!current.getWorking()) { i++; continue; }
            int j = i;
            while (j + 1 < hours.size()
                    && hours.get(j + 1).getWorking()
                    && java.util.Objects.equals(hours.get(j + 1).getOpenTime(), current.getOpenTime())
                    && java.util.Objects.equals(hours.get(j + 1).getCloseTime(), current.getCloseTime())
                    && hours.get(j + 1).getDayOfWeek() == hours.get(j).getDayOfWeek() + 1) {
                j++;
            }
            String from = names[Math.floorMod(current.getDayOfWeek() - 1, 7)];
            String to = names[Math.floorMod(hours.get(j).getDayOfWeek() - 1, 7)];
            String range = i == j ? from : from + "-" + to;
            parts.add(range + ": " + current.getOpenTime() + "-" + current.getCloseTime());
            i = j + 1;
        }
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    private PartnerBrief buildBrief(Partner p) {
        var hours = hoursRepo.findRawByPartner(p.getId());
        // Та же формула, что у карты и плашки «закрыто» у бокса: график,
        // выходные и выключенный приём заказов.
        boolean openNow = openStatus.closedAmong(List.of(p.getId())).isEmpty();
        return new PartnerBrief(
                p.getId(), p.getName(), p.getLogoUrl(), p.getCoverUrl(),
                p.getRatingCached(), p.getRatingCount(),
                p.getAddress(),
                p.getCategoryId() == null ? null : p.getCategoryId().toString(),
                summarize(hours),
                hours.stream().map(h -> new PartnerBrief.DayHours(
                        h.getDayOfWeek(), h.getWorking(), h.getOpenTime(), h.getCloseTime())).toList(),
                openNow);
    }

    private PartnerBrief cachedOrLoad(UUID id) {
        String key = KEY + id;
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            try { return mapper.readValue(cached, PartnerBrief.class); }
            catch (Exception ignored) { redis.delete(key); }
        }
        PartnerBrief brief = buildBrief(partners.byId(id));
        try { redis.opsForValue().set(key, mapper.writeValueAsString(brief), CACHE_TTL); }
        catch (Exception ignored) { /* cache best-effort */ }
        return brief;
    }

    public record PartnerBrief(
            UUID id,
            String name,
            String logoUrl,
            /** Обложка заведения для карточки в ленте. null — не загружена. */
            String coverUrl,
            BigDecimal rating,
            int ratingCount,
            String addressShort,
            String cuisine,
            /** Готовая строка для карточки: «Пн-Вс: 09:00-24:00». null — часы не заданы. */
            String workingHours,
            /** Часы по дням, 1 = понедельник, для экранов, где нужна разбивка. */
            List<DayHours> hours,
            /** Заведение принимает заказы прямо сейчас. */
            boolean openNow
    ) {
        public record DayHours(int dayOfWeek, boolean working, String open, String close) {}
    }

    /** Публичный эндпоинт: без потолка один запрос с тысячами id грузил базу/Redis. */
    public record BriefBulkRequest(@NotEmpty @jakarta.validation.constraints.Size(max = 500) List<UUID> ids) {}

    @Operation(summary = "Brief партнёра (легкая карточка для ленты)")
    @GetMapping("/{id}/brief")
    public ResponseEntity<PartnerBrief> get(@PathVariable UUID id) {
        return ResponseEntity.ok(cachedOrLoad(id));
    }

    @Operation(summary = "Bulk brief — массив id (избегаем N+1 при списке боксов)")
    @PostMapping("/brief")
    public ResponseEntity<List<PartnerBrief>> bulk(@Valid @RequestBody BriefBulkRequest req) {
        java.util.Set<UUID> ids = new java.util.LinkedHashSet<>(req.ids()); // повторы не грузим дважды
        List<PartnerBrief> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            try { out.add(cachedOrLoad(id)); }
            catch (Exception e) { /* missing partner — skip, фронт игнорит */ }
        }
        return ResponseEntity.ok(out);
    }
}
