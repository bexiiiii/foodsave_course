package kz.foodsave.loyaltyservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kz.foodsave.loyaltyservice.application.LoyaltyService;
import kz.foodsave.loyaltyservice.domain.Promocode;
import kz.foodsave.loyaltyservice.domain.UserScore;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@RestController
@Tag(name = "Loyalty")
public class LoyaltyController {

    private final LoyaltyService loyalty;

    public LoyaltyController(LoyaltyService loyalty) {
        this.loyalty = loyalty;
    }

    /**
     * level — код для логики приложения (KEEPER), levelTitle — что показать
     * человеку («Хранитель еды»). Раньше на экран попадал сам код.
     */
    public record ScoreResponse(UUID userId, long points, String level,
                                 long foodSavedGrams, int ordersCompleted, String referralCode,
                                 String levelTitle, String nextLevel, String nextLevelTitle,
                                 Long pointsToNextLevel, int progressPercent) {
        static ScoreResponse from(UserScore s, int completedOrders) {
            var info = LoyaltyService.levelInfo(completedOrders);
            return new ScoreResponse(s.getUserId(), s.getPoints(), info.level(),
                    s.getFoodSavedGrams(), completedOrders, s.getReferralCode(),
                    info.levelTitle(), info.nextLevel(), info.nextLevelTitle(),
                    info.pointsToNextLevel(), info.progressPercent());
        }
    }

    public record ReferralRequest(@NotBlank @Size(max = 16) String referralCode) {}

    public record ApplyPromoRequest(@NotBlank String code,
                                    @NotNull @DecimalMin("0.00") BigDecimal orderAmount,
                                    /** Заведение из корзины — для промокодов конкретного заведения. */
                                    UUID partnerId) {}

    /**
     * discount / totalAfterDiscount — в тенге, готово для экрана корзины.
     * error — текст для человека, errorCode — для логики приложения.
     */
    public record ApplyPromoResponse(boolean valid, long discountCents, String error,
                                     String errorCode, String code, String label,
                                     BigDecimal discount, BigDecimal totalAfterDiscount) {}

    public record CreatePromoRequest(
            @NotBlank @Size(max = 64) String code,
            @NotNull Promocode.Type type,
            @NotNull @DecimalMin("0.00") BigDecimal value,
            @DecimalMin("0.00") BigDecimal minOrderAmount,
            Integer maxUses,
            Instant validFrom,
            Instant validTo,
            UUID partnerId
    ) {}

    public record PromoResponse(UUID id, String code, Promocode.Type type, BigDecimal value,
                                Integer maxUses, int usesCount, boolean active,
                                BigDecimal minOrderAmount, Instant validFrom, Instant validTo,
                                UUID partnerId, Instant createdAt) {
        static PromoResponse from(Promocode p) {
            return new PromoResponse(p.getId(), p.getCode(), p.getType(), p.getValue(),
                    p.getMaxUses(), p.getUsesCount(), p.isActive(),
                    p.getMinOrderAmount(), p.getValidFrom(), p.getValidTo(),
                    p.getPartnerId(), p.getCreatedAt());
        }
    }

    @Operation(
            summary = "Баллы и уровень текущего пользователя",
            description = """
                    points — накопленные баллы, level — уровень программы
                    (NEWCOMER до 49 → FOOD_SAVER 50-99 → ECO_HERO 100-249 → FOODSAVE_LEGEND от 250),
                    foodSavedGrams — сколько еды спасено,
                    ordersCompleted — завершённые заказы, referralCode — код для приглашений.

                    Баллы начисляются при завершении заказа и за приглашения; история начислений
                    доступна администраторам через /api/v1/admin/bonus/{userId}/history.
                    """,
            tags = "Bonus program")
    @GetMapping("/api/v1/loyalty/score")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ScoreResponse> myScore() {
        UUID userId = currentUserId();
        return ResponseEntity.ok(ScoreResponse.from(
                loyalty.scoreOf(userId), loyalty.completedOrderCount(userId)));
    }

    @Operation(summary = "Привязать рефералку", tags = "Referral")
    @PostMapping("/api/v1/loyalty/referral")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<ScoreResponse> setReferral(@Valid @RequestBody ReferralRequest req) {
        UUID userId = currentUserId();
        return ResponseEntity.ok(ScoreResponse.from(
                loyalty.registerReferral(userId, req.referralCode()), loyalty.completedOrderCount(userId)));
    }

    public record ReferralResponse(String code, String shareUrl, String deepLink,
                                   long points, int completedOrders, long foodSavedGrams) {
        static ReferralResponse from(UserScore score) {
            String code = score.getReferralCode();
            return new ReferralResponse(code, "https://dev.foodsave.kz/ref/" + code,
                    "foodsave://ref/" + code, score.getPoints(),
                    score.getOrdersCompleted(), score.getFoodSavedGrams());
        }
    }

    @Operation(
            summary = "Мой реферальный код и статистика",
            description = """
                    Код, готовая ссылка для шеринга и диплинк, плюс собственные счётчики.
                    Список приглашённых — отдельной ручкой /api/v1/loyalty/referral/invitees.
                    """,
            tags = "Referral")
    @GetMapping("/api/v1/loyalty/referral")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<ReferralResponse> referral() {
        return ResponseEntity.ok(ReferralResponse.from(loyalty.scoreOf(currentUserId())));
    }

    /**
     * Приглашённый: имени и почты здесь нет специально — это чужие персональные
     * данные, приглашающему достаточно видеть факт и статус.
     */
    public record InviteeResponse(UUID userId, java.time.Instant joinedAt,
                                  int ordersCompleted, String status) {}

    public record InviteesResponse(String referralCode, int total, int completed,
                                   java.util.List<InviteeResponse> invitees) {}

    @Operation(
            summary = "Мои приглашения — кого я привёл по реферальному коду",
            description = """
                    Список тех, кто зарегистрировался по вашему коду, свежие сверху.

                    status = PENDING — человек зарегистрировался, но ещё не завершил ни одного заказа;
                    COMPLETED — заказ есть, приглашение засчитано.

                    Имя и почта приглашённого не возвращаются: это персональные данные другого
                    пользователя, приглашающему достаточно факта и статуса.
                    """,
            tags = "Referral")
    @GetMapping("/api/v1/loyalty/referral/invitees")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<InviteesResponse> invitees() {
        UUID me = currentUserId();
        var list = loyalty.inviteesOf(me).stream()
                .map(s -> new InviteeResponse(s.getUserId(), s.getCreatedAt(), s.getOrdersCompleted(),
                        s.getOrdersCompleted() > 0 ? "COMPLETED" : "PENDING"))
                .toList();
        int completed = (int) list.stream().filter(i -> "COMPLETED".equals(i.status())).count();
        return ResponseEntity.ok(new InviteesResponse(
                loyalty.scoreOf(me).getReferralCode(), list.size(), completed, list));
    }

    @Operation(summary = "Проверить промокод и получить размер скидки")
    @PostMapping("/api/v1/loyalty/promo/apply")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<ApplyPromoResponse> applyPromo(@Valid @RequestBody ApplyPromoRequest req) {
        long cents = req.orderAmount().setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        var r = loyalty.validatePromo(req.code(), cents, req.partnerId(), currentUserId());
        BigDecimal discount = BigDecimal.valueOf(r.discountCents()).movePointLeft(2);
        return ResponseEntity.ok(new ApplyPromoResponse(r.valid(), r.discountCents(), r.error(),
                r.errorCode(), r.promo() == null ? req.code().trim().toUpperCase() : r.promo().getCode(),
                r.label(), discount, req.orderAmount().subtract(discount).max(BigDecimal.ZERO)));
    }

    // ────────────────────────── Admin ──────────────────────────

    @Operation(summary = "Admin: создать промокод")
    @PostMapping("/api/v1/admin/promo/create")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public ResponseEntity<PromoResponse> createPromo(@Valid @RequestBody CreatePromoRequest req) {
        UUID admin = currentUserId();
        Promocode p = new Promocode(req.code(), req.type(), req.value(),
                req.validFrom(), req.validTo(), admin);
        if (req.minOrderAmount() != null) p.setMinOrderAmount(req.minOrderAmount());
        if (req.maxUses() != null) p.setMaxUses(req.maxUses());
        if (req.partnerId() != null) p.setPartnerId(req.partnerId());
        return ResponseEntity.ok(PromoResponse.from(loyalty.createPromocode(p)));
    }

    @Operation(summary = "Admin: список промокодов")
    @GetMapping("/api/v1/admin/promo")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public org.springframework.data.domain.Page<PromoResponse> listPromos(
            org.springframework.data.domain.Pageable pageable) {
        return loyalty.listPromocodes(pageable).map(PromoResponse::from);
    }

    @Operation(summary = "Admin: включить/выключить промокод")
    @PutMapping("/api/v1/admin/promo/{id}/active")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public ResponseEntity<PromoResponse> togglePromo(@PathVariable UUID id,
                                                     @RequestBody Boolean active) {
        return ResponseEntity.ok(PromoResponse.from(loyalty.togglePromocode(id, Boolean.TRUE.equals(active))));
    }

    @Operation(summary = "Личный impact: спасено еды, CO₂, ранг", tags = "Bonus program")
    @GetMapping("/api/v1/loyalty/impact")
    @PreAuthorize("hasRole('CUSTOMER')")
    public LoyaltyService.Impact impact() {
        return loyalty.impactOf(currentUserId());
    }

    @Operation(summary = "FoodSave streak: непрерывные недели с завершёнными заказами", tags = "Bonus program")
    @GetMapping("/api/v1/loyalty/streak")
    @PreAuthorize("hasRole('CUSTOMER')")
    public LoyaltyService.Streak streak() {
        return loyalty.streakOf(currentUserId());
    }

    @Operation(summary = "Лидерборд по спасённой еде (топ-20)",
            description = """
                    Кроме цифр — rank, displayName («Бехруз Т.»), avatarUrl, levelTitle и isMe
                    (подсветить свою строку). Фамилию целиком в общем рейтинге не показываем.
                    """)
    @GetMapping("/api/v1/loyalty/leaderboard")
    @PreAuthorize("isAuthenticated()")
    public java.util.List<LoyaltyService.LeaderRow> leaderboard() {
        return loyalty.leaderboard(currentUserId());
    }

    @Operation(summary = "Мои ачивки: все, с прогрессом",
            description = "Полученные (earned=true) и следующие цели: title, description, icon, progress/target.")
    @GetMapping("/api/v1/loyalty/achievements")
    @PreAuthorize("isAuthenticated()")
    public java.util.List<LoyaltyService.AchievementView> myAchievements() {
        return loyalty.achievementCatalog(currentUserId());
    }

    // ────────────────────── Bonus rules (screen 63) ──────────────────────

    public record BonusRulesRequest(
            @NotNull BigDecimal pointToKzt, @NotNull BigDecimal cashbackPercent,
            @NotNull BigDecimal maxPayPercent, int expiryDays, int firstOrderBonus,
            int referralInviterBonus, int referralInviteeBonus) {}

    @Operation(summary = "Admin: получить правила бонусной программы", tags = "Bonus program")
    @GetMapping("/api/v1/admin/bonus/rules")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public kz.foodsave.loyaltyservice.domain.BonusRules getRules() {
        return loyalty.rules();
    }

    @Operation(summary = "Admin: обновить правила бонусной программы", tags = "Bonus program")
    @PutMapping("/api/v1/admin/bonus/rules")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public kz.foodsave.loyaltyservice.domain.BonusRules updateRules(@Valid @RequestBody BonusRulesRequest req) {
        return loyalty.updateRules(req.pointToKzt(), req.cashbackPercent(), req.maxPayPercent(),
                req.expiryDays(), req.firstOrderBonus(), req.referralInviterBonus(),
                req.referralInviteeBonus(), currentUserId());
    }

    // ────────────────────── Ручная корректировка (screen 64) ──────────────────────

    public record AdjustRequest(@NotNull UUID userId, int delta, @NotBlank String reason) {}

    @Operation(summary = "Admin: ручное начисление/списание бонусов", tags = "Bonus program")
    @PostMapping("/api/v1/admin/bonus/adjust")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<ScoreResponse> adjust(@Valid @RequestBody AdjustRequest req) {
        return ResponseEntity.ok(ScoreResponse.from(
                loyalty.adjust(req.userId(), req.delta(), req.reason(), currentUserId()),
                loyalty.completedOrderCount(req.userId())));
    }

    /**
     * Строка журнала ручных корректировок. reason — текст, который ввёл админ
     * (без префикса ADJUSTMENT:), adminId — кто провёл; для записей до появления
     * колонки created_by он null.
     */
    public record AdjustmentRow(UUID id, UUID userId, int delta, String reason,
                                UUID adminId, Instant createdAt) {
        static AdjustmentRow from(kz.foodsave.loyaltyservice.domain.ScoreEvent e) {
            String reason = e.getNote();
            if (reason == null) {
                String tag = e.getReason();
                String prefix = kz.foodsave.loyaltyservice.domain.ScoreEvent.REASON_ADJUSTMENT + ":";
                reason = tag.startsWith(prefix) ? tag.substring(prefix.length()) : null;
            }
            return new AdjustmentRow(e.getId(), e.getUserId(), e.getDeltaPoints(), reason,
                    e.getCreatedBy(), e.getCreatedAt());
        }
    }

    @Operation(summary = "Admin: журнал ручных корректировок бонусов",
            description = """
                    Свежие сверху, постранично (page, size). userId — только по одному пользователю.
                    Поля: id, userId, delta, reason, adminId, createdAt.
                    """,
            tags = "Bonus program")
    @GetMapping("/api/v1/admin/bonus/adjustments")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public org.springframework.data.domain.Page<AdjustmentRow> adjustments(
            @RequestParam(required = false) UUID userId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var pageable = org.springframework.data.domain.PageRequest.of(
                Math.max(0, page), Math.min(Math.max(1, size), 200));
        return loyalty.adjustments(userId, pageable).map(AdjustmentRow::from);
    }

    @Operation(summary = "Admin: бонусный баланс пользователя",
            description = """
                    points — баланс в бонусах, valueKzt — его стоимость по текущему курсу
                    pointToKzt из правил бонусной программы. Строку очков не создаёт:
                    у пользователя без начислений — нулевой баланс.
                    """,
            tags = "Bonus program")
    @GetMapping("/api/v1/admin/bonus/{userId}/balance")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public LoyaltyService.Balance balance(@PathVariable UUID userId) {
        return loyalty.balanceOf(userId);
    }

    @Operation(summary = "Admin: история бонусных операций пользователя", tags = "Bonus program")
    @GetMapping("/api/v1/admin/bonus/{userId}/history")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public java.util.List<kz.foodsave.loyaltyservice.domain.ScoreEvent> history(@PathVariable UUID userId) {
        return loyalty.history(userId);
    }

    @Operation(summary = "Ачивки пользователя")
    @GetMapping("/api/v1/loyalty/{userId}/achievements")
    @PreAuthorize("isAuthenticated()")
    public java.util.List<LoyaltyService.AchievementView> achievements(@PathVariable UUID userId) {
        return loyalty.achievementCatalog(userId).stream()
                .filter(LoyaltyService.AchievementView::earned).toList();
    }

    // ────────────────────── Referral campaigns ──────────────────────

    public record CampaignRequest(
            @NotBlank String name,
            @NotNull @PositiveOrZero Integer inviterBonus,
            @NotNull @PositiveOrZero Integer inviteeBonus,
            String audience,
            @NotNull Instant startsAt, Instant endsAt, boolean active) {}

    @Operation(summary = "Admin: список реферальных кампаний", tags = "Referral")
    @GetMapping("/api/v1/admin/referral/campaigns")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public java.util.List<kz.foodsave.loyaltyservice.domain.ReferralCampaign> campaigns() {
        return loyalty.listCampaigns();
    }

    @Operation(summary = "Admin: создать реферальную кампанию", tags = "Referral")
    @PostMapping("/api/v1/admin/referral/campaigns")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public kz.foodsave.loyaltyservice.domain.ReferralCampaign createCampaign(@Valid @RequestBody CampaignRequest req) {
        return loyalty.createCampaign(new kz.foodsave.loyaltyservice.domain.ReferralCampaign(
                req.name(), req.inviterBonus(), req.inviteeBonus(), req.audience(),
                req.startsAt(), req.endsAt(), req.active(), currentUserId()));
    }

    @Operation(summary = "Admin: статистика рефералки",
            description = """
                    За последние days дней (по умолчанию 30): invited / registered — сколько
                    зарегистрировались по реферальному коду (отправленные приглашения не хранятся,
                    поэтому числа совпадают), firstOrder — из них с завершённым заказом,
                    bonusesGranted — реферальных бонусов начислено обеим сторонам,
                    topReferrers — топ-10 пригласивших: userId, invited, converted.
                    """,
            tags = "Referral")
    @GetMapping("/api/v1/admin/referral/stats")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public LoyaltyService.ReferralStats referralStats(@RequestParam(defaultValue = "30") int days) {
        return loyalty.referralStats(days);
    }

    @Operation(summary = "Admin: пауза/активация кампании", tags = "Referral")
    @PutMapping("/api/v1/admin/referral/campaigns/{id}/active")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public kz.foodsave.loyaltyservice.domain.ReferralCampaign toggleCampaign(@PathVariable UUID id,
                                                                             @RequestBody Boolean active) {
        return loyalty.toggleCampaign(id, Boolean.TRUE.equals(active));
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
