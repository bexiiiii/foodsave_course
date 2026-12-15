package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.api.dto.PartnerApplicationDtos;
import kz.foodsave.partnerservice.api.dto.PartnerDtos;
import kz.foodsave.partnerservice.domain.CuisineCategory;
import kz.foodsave.partnerservice.domain.CuisineCategoryRepository;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerApplication;
import kz.foodsave.partnerservice.domain.PartnerApplicationDetails;
import kz.foodsave.partnerservice.domain.PartnerApplicationRepository;
import kz.foodsave.partnerservice.grpc.AuthOwnerClient;
import kz.foodsave.proto.auth.CreatePendingPartnerOwnerResponse;
import kz.foodsave.proto.auth.PartnerOwnerResult;
import kz.foodsave.shared.domain.event.partner.PartnerApplicationSubmittedEvent;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Заявки «Подключить заведение»: любой бизнес Казахстана оставляет всё для
 * карточки и выбирает пароль. Аккаунт владельца создаётся выключенным в
 * auth-service; «Принять» в админке заводит заведение и включает вход.
 */
@Service
public class PartnerApplicationService {

    private static final Logger log = LoggerFactory.getLogger(PartnerApplicationService.class);

    /** Не больше 5 заявок в час с одного IP. */
    public static final int LIMIT_PER_HOUR = 5;
    private static final Duration WINDOW = Duration.ofHours(1);
    private static final List<String> OPEN = List.of(
            PartnerApplication.Status.NEW.name(), PartnerApplication.Status.CONTACTED.name());

    private final PartnerApplicationRepository repo;
    private final PartnerService partners;
    private final AvailabilityService availability;
    private final AuthOwnerClient auth;
    private final EventPublisher events;
    private final StringRedisTemplate redis;
    private final CuisineCategoryRepository categories;
    /** Запасной счётчик, если Redis недоступен: ip → [начало окна, количество]. */
    private final Map<String, long[]> localCounters = new ConcurrentHashMap<>();

    public PartnerApplicationService(PartnerApplicationRepository repo, PartnerService partners,
                                     AvailabilityService availability, AuthOwnerClient auth,
                                     EventPublisher events, StringRedisTemplate redis,
                                     CuisineCategoryRepository categories) {
        this.repo = repo;
        this.partners = partners;
        this.availability = availability;
        this.auth = auth;
        this.events = events;
        this.redis = redis;
        this.categories = categories;
    }

    /** @return true, если с этого IP ещё можно подать заявку (и засчитывает попытку). */
    public boolean tryAcquire(String ip) {
        String key = ip == null || ip.isBlank() ? "unknown" : ip;
        try {
            Long n = redis.opsForValue().increment("partner-app:rl:" + key);
            if (n != null && n == 1L) redis.expire("partner-app:rl:" + key, WINDOW);
            return n == null || n <= LIMIT_PER_HOUR;
        } catch (Exception e) {
            log.warn("partner application rate limit via redis failed, using local counter: {}", e.getMessage());
            long now = System.currentTimeMillis();
            long[] c = localCounters.compute(key, (k, v) ->
                    v == null || now - v[0] > WINDOW.toMillis() ? new long[]{now, 1} : new long[]{v[0], v[1] + 1});
            if (localCounters.size() > 10_000) localCounters.clear();
            return c[1] <= LIMIT_PER_HOUR;
        }
    }

    /** +7XXXXXXXXXX или исключение. Принимает 8XXXXXXXXXX и любые разделители. */
    public static String normalizePhone(String raw) {
        String digits = raw == null ? "" : raw.replaceAll("\\D", "");
        if (digits.length() == 11 && digits.charAt(0) == '8') digits = "7" + digits.substring(1);
        if (digits.length() == 10) digits = "7" + digits;
        if (digits.length() != 11 || digits.charAt(0) != '7') {
            throw new FoodSaveException("BAD_REQUEST", "Укажите казахстанский номер +7XXXXXXXXXX");
        }
        return "+" + digits;
    }

    /**
     * Сохраняет заявку и заводит выключенный аккаунт владельца. Не в одной
     * транзакции с gRPC: аккаунт создаётся первым, а если не сохранилась
     * заявка — удаляется.
     */
    public PartnerApplication submit(PartnerApplicationDtos.SubmitRequest r, String clientIp) {
        String phone = normalizePhone(r.phone());
        String email = r.email().trim().toLowerCase(Locale.ROOT);
        // Ночной график (22:00–04:00) допустим — запрещаем только одинаковое время.
        if (r.openingTime().equals(r.closingTime())) {
            throw new FoodSaveException("BAD_REQUEST", "Время открытия и закрытия совпадают");
        }
        PartnerApplicationDetails details = details(r);
        if (r.password().trim().equalsIgnoreCase(email)) {
            throw new FoodSaveException("PASSWORD_REJECTED", "Пароль не должен совпадать с email");
        }
        if (repo.existsByEmailIgnoreCaseAndStatusIn(email, OPEN)) {
            throw new ConflictException("Этот email уже зарегистрирован");
        }
        UUID id = UUID.randomUUID();
        CreatePendingPartnerOwnerResponse owner = auth.createPendingOwner(email, r.password(),
                r.ownerFirstName().trim(), r.ownerLastName().trim(), phone, r.locale(), id.toString());
        switch (owner.getStatus()) {
            case OK -> { }
            case EMAIL_EXISTS -> throw new ConflictException("Этот email уже зарегистрирован");
            case PASSWORD_REJECTED -> throw new FoodSaveException("PASSWORD_REJECTED", owner.getMessage());
            default -> throw new FoodSaveException("APPLICATION_FAILED",
                    "Не удалось отправить заявку, попробуйте позже");
        }
        UUID keycloakUserId = UUID.fromString(owner.getKeycloakUserId());
        PartnerApplication a = new PartnerApplication(id, r.name().trim(), blankToNull(r.categorySlug()),
                r.cityId(), blankToNull(r.cityName()), r.address().trim(), r.latitude(), r.longitude(),
                r.openingTime(), r.closingTime(), r.ownerFirstName().trim(), r.ownerLastName().trim(),
                email, phone, blankToNull(r.comment()),
                r.locale() == null || r.locale().isBlank() ? "ru" : r.locale(),
                r.source() == null || r.source().isBlank() ? "PARTNER_APP" : r.source().trim(), clientIp);
        a.attachOwnerAccount(keycloakUserId);
        a.setDetails(details);
        PartnerApplication saved;
        try {
            saved = repo.save(a);
        } catch (RuntimeException e) {
            try {
                auth.discardPendingOwner(keycloakUserId.toString(), "", "");
            } catch (RuntimeException cleanup) {
                log.warn("could not remove pending owner after failed application save: {}", cleanup.getMessage());
            }
            throw e;
        }
        try {
            events.publish(RabbitExchanges.PARTNER_EVENTS, RabbitExchanges.Routing.PARTNER_APPLICATION_SUBMITTED,
                    new PartnerApplicationSubmittedEvent(saved.getId().toString(), saved.getName(),
                            saved.getCategorySlug(), saved.getCityName(),
                            (saved.getOwnerFirstName() + " " + nz(saved.getOwnerLastName())).trim(),
                            saved.getPhone()),
                    "PARTNER_APPLICATION_SUBMITTED");
        } catch (Exception e) {
            // Заявка сохранена и видна в админке — без пуша она не теряется.
            log.warn("partner application {} event publish failed: {}", saved.getId(), e.getMessage());
        }
        log.info("partner application {} submitted", saved.getId());
        return saved;
    }

    /**
     * Необязательные поля формы: кухни, рабочие дни, часы по дням, юрлицо.
     * Проверяется до создания аккаунта в Keycloak, чтобы ошибка формы не
     * оставляла выключенного владельца.
     */
    PartnerApplicationDetails details(PartnerApplicationDtos.SubmitRequest r) {
        List<Integer> days = r.workingDays() == null ? List.of() : r.workingDays();
        if (new HashSet<>(days).size() != days.size()) {
            throw new FoodSaveException("BAD_REQUEST", "Рабочие дни повторяются");
        }
        List<PartnerApplicationDetails.DayHours> schedule = new java.util.ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (PartnerApplicationDtos.DayHours h : r.schedule() == null
                ? List.<PartnerApplicationDtos.DayHours>of() : r.schedule()) {
            if (!seen.add(h.day())) {
                throw new FoodSaveException("BAD_REQUEST", "День недели в графике повторяется");
            }
            // Ночной график допустим — запрещаем только одинаковое время.
            if (h.open().equals(h.close())) {
                throw new FoodSaveException("BAD_REQUEST", "Время открытия и закрытия совпадают");
            }
            schedule.add(new PartnerApplicationDetails.DayHours(h.day(), h.open().toString(), h.close().toString()));
        }
        schedule.sort(java.util.Comparator.comparing(PartnerApplicationDetails.DayHours::day));
        return new PartnerApplicationDetails(mainFirst(knownDishSlugs(r.cuisineSlugs()), r.mainCuisineSlug()),
                days.stream().sorted().toList(), schedule,
                blankToNull(r.legalName()), blankToNull(r.bin()), blankToNull(r.ownershipType()));
    }

    /** Основная кухня — первая в списке: так её видит администратор и по ней заполняется заведение. */
    private static List<String> mainFirst(List<String> slugs, String main) {
        if (main == null || main.isBlank() || !slugs.contains(main.trim()) || slugs.get(0).equals(main.trim())) {
            return slugs;
        }
        List<String> ordered = new java.util.ArrayList<>(slugs);
        ordered.remove(main.trim());
        ordered.add(0, main.trim());
        return ordered;
    }

    /**
     * Кухни, как и categorySlug, — подсказка администратору, а не повод
     * отклонить заявку: незнакомые и скрытые слаги и не-DISH отбрасываем молча.
     */
    private List<String> knownDishSlugs(List<String> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        Set<String> wanted = new LinkedHashSet<>();
        for (String s : raw) if (s != null && !s.isBlank()) wanted.add(s.trim());
        if (wanted.isEmpty()) return List.of();
        Set<String> dish = new HashSet<>();
        for (CuisineCategory c : categories.findBySlugIn(wanted)) {
            if ("DISH".equalsIgnoreCase(c.getKind()) && !c.isHidden()) dish.add(c.getSlug());
        }
        return wanted.stream().filter(dish::contains).toList();
    }

    @Transactional(readOnly = true)
    public List<PartnerApplication> list(PartnerApplication.Status status, int limit) {
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, 500)));
        return status == null ? repo.findAllByOrderByCreatedAtDesc(page)
                : repo.findByStatusOrderByCreatedAtDesc(status.name(), page);
    }

    @Transactional(readOnly = true)
    public PartnerApplication byId(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("PartnerApplication", id.toString()));
    }

    @Transactional
    public PartnerApplication markContacted(UUID id, UUID adminId) {
        PartnerApplication a = open(id);
        a.markContacted(adminId);
        return a;
    }

    /**
     * «Принять»: заведение заводится так же, как «Создать заведение» в админке,
     * владельцем становится аккаунт из заявки, затем auth-service включает вход
     * и пишет владельцу. Не включился аккаунт — откатывается и заведение.
     */
    @Transactional
    public PartnerApplication approve(UUID id, PartnerApplicationDtos.ApproveRequest edit, UUID adminId) {
        PartnerApplication a = open(id);
        if (a.getOwnerKeycloakUserId() == null) {
            throw new FoodSaveException("BAD_REQUEST", "У заявки нет аккаунта владельца");
        }
        PartnerApplicationDtos.ApproveRequest e = edit == null
                ? new PartnerApplicationDtos.ApproveRequest(null, null, null, null, null, null, null, null, null)
                : edit;
        LocalTime open = e.openingTime() != null ? e.openingTime() : a.getOpeningTime();
        LocalTime close = e.closingTime() != null ? e.closingTime() : a.getClosingTime();
        if ((open == null) != (close == null)) {
            throw new FoodSaveException("BAD_REQUEST", "Opening and closing times must be provided together");
        }
        String name = e.name() != null && !e.name().isBlank() ? e.name().trim() : a.getName();
        var req = new PartnerDtos.AdminCreateRequest(
                name,
                e.cityId() != null ? e.cityId() : a.getCityId(),
                null,
                e.address() != null && !e.address().isBlank() ? e.address().trim() : a.getAddress(),
                e.latitude() != null ? e.latitude() : a.getLatitude(),
                e.longitude() != null ? e.longitude() : a.getLongitude(),
                a.getOwnerKeycloakUserId(),
                e.categorySlug() != null && !e.categorySlug().isBlank() ? e.categorySlug() : a.getCategorySlug(),
                open, close, a.getLocale(),
                e.activate() == null || e.activate(),
                a.getEmail());
        Partner partner = partners.createByAdmin(req);
        if (open != null) applyHours(partner.getId(), a.getDetails(), open, close);
        // Основная категория еды — первая кухня заявки: панель подставит её в категорию нового бокса.
        if (!a.getDetails().cuisineSlugs().isEmpty()) {
            partner.setMainFoodCategory(a.getDetails().cuisineSlugs().get(0));
        }
        PartnerOwnerResult r = auth.activateOwner(a.getOwnerKeycloakUserId().toString(),
                partner.getId().toString(), partner.getName());
        if (!r.getOk()) {
            throw new FoodSaveException("OWNER_ACTIVATION_FAILED",
                    r.getMessage().isBlank() ? "Не удалось включить аккаунт владельца" : r.getMessage());
        }
        a.approve(adminId, partner.getId());
        log.info("partner application {} approved → partner {}", a.getId(), partner.getId());
        return a;
    }

    /**
     * Часы заведения из заявки: нерабочие дни выключены, у дней из графика —
     * свои часы, у остальных — общие (с правкой администратора, если была).
     */
    private void applyHours(UUID partnerId, PartnerApplicationDetails d, LocalTime open, LocalTime close) {
        if (d.workingDays().isEmpty() && d.schedule().isEmpty()) {
            availability.copyToAllDays(partnerId, true, open, close);
            return;
        }
        Map<Integer, PartnerApplicationDetails.DayHours> perDay = new HashMap<>();
        for (PartnerApplicationDetails.DayHours h : d.schedule()) perDay.put(h.day(), h);
        for (short day = 1; day <= 7; day++) {
            boolean working = d.workingDays().isEmpty() || d.workingDays().contains((int) day);
            PartnerApplicationDetails.DayHours h = perDay.get((int) day);
            availability.setHours(partnerId, day, working,
                    h != null ? LocalTime.parse(h.open()) : open,
                    h != null ? LocalTime.parse(h.close()) : close);
        }
    }

    /** «Отклонить»: аккаунт заявителя удаляется, ему уходит письмо с причиной. */
    @Transactional
    public PartnerApplication reject(UUID id, String reason, UUID adminId) {
        PartnerApplication a = open(id);
        if (a.getOwnerKeycloakUserId() != null) {
            PartnerOwnerResult r = auth.discardPendingOwner(a.getOwnerKeycloakUserId().toString(),
                    reason.trim(), a.getName());
            if (!r.getOk()) {
                throw new FoodSaveException("OWNER_DISCARD_FAILED",
                        r.getMessage().isBlank() ? "Не удалось удалить аккаунт заявителя" : r.getMessage());
            }
        }
        a.reject(adminId, reason.trim());
        return a;
    }

    private PartnerApplication open(UUID id) {
        PartnerApplication a = repo.findById(id)
                .orElseThrow(() -> new NotFoundException("PartnerApplication", id.toString()));
        if (a.isClosed()) {
            throw new ConflictException("Заявка уже " + ("APPROVED".equals(a.getStatus()) ? "принята" : "отклонена"));
        }
        return a;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String nz(String v) { return v == null ? "" : v; }
}
