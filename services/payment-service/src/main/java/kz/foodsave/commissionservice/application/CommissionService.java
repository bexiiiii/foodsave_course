package kz.foodsave.commissionservice.application;

import kz.foodsave.commissionservice.domain.CategoryOverride;
import kz.foodsave.commissionservice.domain.CommissionHistory;
import kz.foodsave.commissionservice.domain.CommissionRepositories;
import kz.foodsave.commissionservice.domain.GlobalCommission;
import kz.foodsave.commissionservice.domain.PartnerOverride;
import kz.foodsave.commissionservice.grpc.PartnerCategoryClient;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.UUID;

@Service
@Transactional
public class CommissionService {

    private static final String GLOBAL_RATE_KEY = "commission:global:rate";
    private static final Duration CACHE_TTL = Duration.ofMinutes(1);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal DEFAULT_GLOBAL = new BigDecimal("15.00");

    private final CommissionRepositories.GlobalRepo globalRepo;
    private final CommissionRepositories.OverrideRepo overrideRepo;
    private final CommissionRepositories.CategoryRepo categoryRepo;
    private final CommissionRepositories.HistoryRepo historyRepo;
    private final StringRedisTemplate redis;
    private final PartnerCategoryClient partnerCategories;

    public CommissionService(CommissionRepositories.GlobalRepo globalRepo,
                             CommissionRepositories.OverrideRepo overrideRepo,
                             CommissionRepositories.CategoryRepo categoryRepo,
                             CommissionRepositories.HistoryRepo historyRepo,
                             StringRedisTemplate redis,
                             PartnerCategoryClient partnerCategories) {
        this.globalRepo = globalRepo;
        this.overrideRepo = overrideRepo;
        this.categoryRepo = categoryRepo;
        this.historyRepo = historyRepo;
        this.redis = redis;
        this.partnerCategories = partnerCategories;
    }

    @Transactional(readOnly = true)
    public BigDecimal globalRate() {
        String cached = redis.opsForValue().get(GLOBAL_RATE_KEY);
        if (cached != null) {
            try { return new BigDecimal(cached); } catch (NumberFormatException ignored) {}
        }
        BigDecimal rate = globalRepo.findById((short) 1)
                .map(GlobalCommission::getRatePercent)
                .orElse(DEFAULT_GLOBAL);
        redis.opsForValue().set(GLOBAL_RATE_KEY, rate.toPlainString(), CACHE_TTL);
        return rate;
    }

    public BigDecimal updateGlobalRate(BigDecimal newRate, UUID by) {
        validateRate(newRate);
        GlobalCommission g = globalRepo.findById((short) 1)
                .orElseGet(() -> new GlobalCommission(DEFAULT_GLOBAL));
        BigDecimal old = g.getRatePercent();
        g.update(newRate, by);
        globalRepo.save(g);
        historyRepo.save(new CommissionHistory(CommissionHistory.Scope.GLOBAL, null, old, newRate, by));
        redis.opsForValue().set(GLOBAL_RATE_KEY, newRate.toPlainString(), CACHE_TTL);
        return newRate;
    }

    /**
     * Ставка, которая реально применяется к заведению:
     * индивидуальная → ставка категории заведения → глобальная.
     *
     * <p>Категорию спрашиваем у partner-service, только когда индивидуальной
     * ставки нет и хотя бы одна ставка категории вообще задана — иначе лишний
     * gRPC на каждый заказ.</p>
     */
    @Transactional(readOnly = true)
    public Effective effectiveFor(UUID partnerId) {
        java.util.Optional<PartnerOverride> own = overrideRepo.findById(partnerId);
        if (own.isPresent()) {
            return new Effective(own.get().getRatePercent(), true, Effective.SOURCE_PARTNER);
        }
        if (categoryRepo.count() > 0) {
            java.util.Optional<CategoryOverride> byCategory = partnerCategories.categoryOf(partnerId)
                    .flatMap(categoryRepo::findById);
            if (byCategory.isPresent()) {
                return new Effective(byCategory.get().getRatePercent(), true, Effective.SOURCE_CATEGORY);
            }
        }
        return new Effective(globalRate(), false, Effective.SOURCE_GLOBAL);
    }

    public BigDecimal upsertOverride(UUID partnerId, BigDecimal rate, UUID by) {
        validateRate(rate);
        PartnerOverride o = overrideRepo.findById(partnerId)
                .orElse(new PartnerOverride(partnerId, rate, by));
        BigDecimal old = o.getRatePercent();
        o.update(rate, by);
        overrideRepo.save(o);
        historyRepo.save(new CommissionHistory(CommissionHistory.Scope.PARTNER, partnerId, old, rate, by));
        return rate;
    }

    @Transactional(readOnly = true)
    public java.util.List<PartnerOverride> listOverrides() {
        return overrideRepo.findAll();
    }

    public void removeOverride(UUID partnerId, UUID by) {
        PartnerOverride o = overrideRepo.findById(partnerId)
                .orElseThrow(() -> new NotFoundException("PartnerOverride", partnerId.toString()));
        historyRepo.save(new CommissionHistory(CommissionHistory.Scope.PARTNER, partnerId, o.getRatePercent(), globalRate(), by));
        overrideRepo.delete(o);
    }

    // ───────────────────── комиссия по категориям (screen 91) ─────────────────────

    @Transactional(readOnly = true)
    public java.util.List<CategoryOverride> listCategoryRates() {
        return categoryRepo.findAll();
    }

    @Transactional(readOnly = true)
    public java.util.Optional<BigDecimal> categoryRate(UUID categoryId) {
        return categoryRepo.findById(categoryId).map(CategoryOverride::getRatePercent);
    }

    public BigDecimal upsertCategoryRate(UUID categoryId, BigDecimal rate, UUID by) {
        validateRate(rate);
        CategoryOverride c = categoryRepo.findById(categoryId).orElse(null);
        BigDecimal old = c == null ? null : c.getRatePercent();
        if (c == null) {
            c = new CategoryOverride(categoryId, rate, by);
        } else {
            c.update(rate, by);
        }
        categoryRepo.save(c);
        historyRepo.save(new CommissionHistory(CommissionHistory.Scope.CATEGORY, null, categoryId, old, rate, by));
        return rate;
    }

    public void removeCategoryRate(UUID categoryId, UUID by) {
        CategoryOverride c = categoryRepo.findById(categoryId)
                .orElseThrow(() -> new NotFoundException("CategoryOverride", categoryId.toString()));
        historyRepo.save(new CommissionHistory(CommissionHistory.Scope.CATEGORY, null, categoryId,
                c.getRatePercent(), globalRate(), by));
        categoryRepo.delete(c);
    }

    /**
     * Эффективная ставка с учётом категории: partner override → category override → global.
     * Применяется при наличии categoryId (например, на онбординге партнёра).
     */
    @Transactional(readOnly = true)
    public Effective effectiveFor(UUID partnerId, UUID categoryId) {
        return overrideRepo.findById(partnerId)
                .map(o -> new Effective(o.getRatePercent(), true, Effective.SOURCE_PARTNER))
                .or(() -> categoryId == null ? java.util.Optional.empty()
                        : categoryRepo.findById(categoryId)
                                .map(c -> new Effective(c.getRatePercent(), true, Effective.SOURCE_CATEGORY)))
                .orElseGet(() -> new Effective(globalRate(), false, Effective.SOURCE_GLOBAL));
    }

    /** История изменений ставок, новые сверху. Фильтры необязательны. */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<CommissionHistory> history(
            CommissionHistory.Scope scope, UUID partnerId, UUID categoryId,
            org.springframework.data.domain.Pageable pageable) {
        java.util.List<org.springframework.data.jpa.domain.Specification<CommissionHistory>> parts =
                new java.util.ArrayList<>();
        if (scope != null) parts.add((root, q, cb) -> cb.equal(root.get("scope"), scope.name()));
        if (partnerId != null) parts.add((root, q, cb) -> cb.equal(root.get("partnerId"), partnerId));
        if (categoryId != null) parts.add((root, q, cb) -> cb.equal(root.get("categoryId"), categoryId));
        var paging = pageable.getSort().isSorted() ? pageable
                : org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                        org.springframework.data.domain.Sort.by(
                                org.springframework.data.domain.Sort.Direction.DESC, "changedAt"));
        return historyRepo.findAll(org.springframework.data.jpa.domain.Specification.allOf(parts), paging);
    }

    @Transactional(readOnly = true)
    public Calculation calculate(UUID partnerId, long orderAmountCents) {
        Effective eff = effectiveFor(partnerId);
        BigDecimal rate = eff.rate();
        long platformCents = new BigDecimal(orderAmountCents)
                .multiply(rate)
                .divide(HUNDRED, 0, RoundingMode.HALF_UP)
                .longValueExact();
        long partnerCents = orderAmountCents - platformCents;
        return new Calculation(partnerCents, platformCents, rate);
    }

    private static void validateRate(BigDecimal r) {
        if (r == null) throw new IllegalArgumentException("rate is null");
        if (r.signum() < 0 || r.compareTo(HUNDRED) > 0) {
            throw new IllegalArgumentException("rate must be in [0; 100]");
        }
    }

    /**
     * @param override true — ставка не глобальная (своя у заведения или у его категории)
     * @param source   PARTNER, CATEGORY или GLOBAL — откуда взялась ставка
     */
    public record Effective(BigDecimal rate, boolean override, String source) {
        public static final String SOURCE_PARTNER = "PARTNER";
        public static final String SOURCE_CATEGORY = "CATEGORY";
        public static final String SOURCE_GLOBAL = "GLOBAL";

        public Effective(BigDecimal rate, boolean override) {
            this(rate, override, override ? SOURCE_PARTNER : SOURCE_GLOBAL);
        }
    }
    public record Calculation(long partnerAmountCents, long platformAmountCents, BigDecimal rateApplied) {}
}
