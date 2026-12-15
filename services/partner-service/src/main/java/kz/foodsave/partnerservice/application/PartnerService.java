package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.api.dto.PartnerDtos;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerRepository;
import kz.foodsave.partnerservice.domain.PartnerStatus;
import kz.foodsave.partnerservice.domain.CuisineCategory;
import kz.foodsave.partnerservice.domain.CuisineCategoryRepository;
import kz.foodsave.partnerservice.domain.PlatformCategory;
import kz.foodsave.partnerservice.domain.PlatformCategoryRepository;
import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import kz.foodsave.shared.domain.event.partner.PartnerApprovedEvent;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional
public class PartnerService {

    private final PartnerRepository repo;
    private final EventPublisher events;
    private final AuditLogRepository auditLog;
    private final CuisineCategoryRepository cuisineCategories;
    private final PlatformCategoryRepository platformCategories;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    public PartnerService(PartnerRepository repo, EventPublisher events, AuditLogRepository auditLog,
                          CuisineCategoryRepository cuisineCategories,
                          PlatformCategoryRepository platformCategories) {
        this.repo = repo;
        this.events = events;
        this.auditLog = auditLog;
        this.cuisineCategories = cuisineCategories;
        this.platformCategories = platformCategories;
    }

    public Partner register(UUID keycloakUserId, PartnerDtos.RegisterRequest req) {
        if (repo.findByKeycloakUserId(keycloakUserId).isPresent()) {
            throw new ConflictException("Partner already exists for this user");
        }
        String slug = uniqueSlug(req.name());
        Partner p = new Partner(keycloakUserId, nextFoodsaveId(), req.name(), slug,
                req.cityId(), req.locale());
        p.setCategoryId(resolveCategoryId(req.categoryId()));
        p.setAddress(req.address());
        p.setLatitude(req.latitude());
        p.setLongitude(req.longitude());
        Partner saved = repo.save(p);
        // Само зарегистрировалось и ждёт модерации — дежурный должен узнать сразу,
        // а не когда в следующий раз откроет вкладку «На модерации».
        events.publish(RabbitExchanges.PARTNER_EVENTS, RabbitExchanges.Routing.PARTNER_REGISTERED,
                new kz.foodsave.shared.domain.event.partner.PartnerRegisteredEvent(
                        saved.getId().toString(), saved.getName(),
                        saved.getCityId() == null ? null : saved.getCityId().toString()),
                "PARTNER_REGISTERED");
        return saved;
    }

    /**
     * Заведение, заведённое администратором.
     *
     * <p>Колонка keycloak_user_id обязательная и уникальная, но живого владельца
     * ещё нет: ставим технический идентификатор, а настоящего владельца
     * привязывают позже — по нему же ищется заведение при входе.</p>
     */
    public Partner createByAdmin(PartnerDtos.AdminCreateRequest req) {
        String slug = uniqueSlug(req.name());
        Partner p = new Partner(req.ownerKeycloakUserId() == null ? UUID.randomUUID() : req.ownerKeycloakUserId(), nextFoodsaveId(), req.name(), slug,
                req.cityId(), req.locale() == null ? "ru" : req.locale());
        p.setCategoryId(resolveCategoryId(req.categoryId(), req.categorySlug()));
        p.setAddress(req.address());
        p.setLatitude(req.latitude());
        p.setLongitude(req.longitude());
        if (req.ownerKeycloakUserId() != null && req.ownerEmail() != null && !req.ownerEmail().isBlank()) {
            p.setOwnerEmail(req.ownerEmail().trim().toLowerCase(Locale.ROOT));
        }
        p.setContactPhone(blankToNull(req.contactPhone()));
        p.setContactEmail(lowerOrNull(req.contactEmail()));
        p.setDescription(blankToNull(req.description()));
        if (req.logoUrl() != null && !req.logoUrl().isBlank()) p.setLogoUrl(req.logoUrl().trim());
        if (req.coverUrl() != null && !req.coverUrl().isBlank()) p.setCoverUrl(req.coverUrl().trim());
        Partner saved = repo.save(p);
        recordAudit("PARTNER_CREATE", saved, PartnerStatus.PENDING, null);
        // Заведение заводит сам администратор — модерация ему не нужна: активно сразу,
        // как после «Одобрить» (то же событие PARTNER_APPROVED). На модерацию — только
        // если в запросе явно activate=false.
        if (!Boolean.FALSE.equals(req.activate())) {
            saved.approve();
            saved = repo.save(saved);
            events.publish(RabbitExchanges.PARTNER_EVENTS, RabbitExchanges.Routing.PARTNER_APPROVED,
                    new PartnerApprovedEvent(saved.getId().toString(), saved.getFoodsaveId(),
                            saved.getName(), null, saved.getLocale()),
                    "PARTNER_APPROVED");
            recordAudit("PARTNER_APPROVE", saved, PartnerStatus.PENDING, "создано администратором");
        }
        return saved;
    }

    /**
     * Снимок полей карточки, которые меняет админская форма. Ключи — как в
     * {@link PartnerDtos.UpdateRequest}, чтобы журнал показывал «было → стало»
     * теми же словами, что и форма.
     */
    private Map<String, Object> editableSnapshot(Partner p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", p.getName());
        m.put("cityId", p.getCityId());
        m.put("categorySlug", categorySlugOf(p));
        m.put("address", p.getAddress());
        m.put("latitude", p.getLatitude());
        m.put("longitude", p.getLongitude());
        m.put("posType", p.getPosType());
        m.put("contactPhone", p.getContactPhone());
        m.put("contactEmail", p.getContactEmail());
        m.put("description", p.getDescription());
        m.put("mainFoodCategory", p.getMainFoodCategory());
        m.put("logoUrl", p.getLogoUrl());
        m.put("coverUrl", p.getCoverUrl());
        m.put("photoUrls", p.getPhotoUrls() == null ? List.of() : List.copyOf(p.getPhotoUrls()));
        return m;
    }

    /**
     * Правка карточки администратором — те же поля, что у самого заведения,
     * плюс город и категория. Пустая строка в posType снимает кассу.
     */
    public Partner updateById(UUID id, PartnerDtos.UpdateRequest req) {
        Partner p = byId(id);
        Map<String, Object> before = editableSnapshot(p);
        if (req.name() != null) p.setName(req.name());
        if (req.address() != null) p.setAddress(req.address());
        if (req.latitude() != null) p.setLatitude(req.latitude());
        if (req.longitude() != null) p.setLongitude(req.longitude());
        if (req.posType() != null) p.setPosType(req.posType().isBlank() ? null : req.posType());
        if (req.cityId() != null) p.setCityId(req.cityId());
        if (req.categorySlug() != null && !req.categorySlug().isBlank()) {
            p.setCategoryId(resolveCategoryId(null, req.categorySlug()));
        }
        if (req.coverUrl() != null) p.setCoverUrl(req.coverUrl().isBlank() ? null : req.coverUrl());
        if (req.logoUrl() != null) p.setLogoUrl(req.logoUrl().isBlank() ? null : req.logoUrl());
        if (req.photoUrls() != null) p.setPhotoUrls(req.photoUrls());
        if (req.contactPhone() != null) p.setContactPhone(blankToNull(req.contactPhone()));
        if (req.contactEmail() != null) p.setContactEmail(lowerOrNull(req.contactEmail()));
        if (req.description() != null) p.setDescription(blankToNull(req.description()));
        if (req.mainFoodCategory() != null) p.setMainFoodCategory(dishSlugOrNull(req.mainFoodCategory()));
        recordChange("PARTNER_UPDATE", p.getId(), before, editableSnapshot(p));
        return p;
    }

    /**
     * Записать в журнал изменение, оставив только поля, которые поменялись.
     * Ничего не поменялось — запись не создаётся.
     */
    public void recordChange(String action, UUID partnerId, Map<String, ?> before, Map<String, ?> after) {
        Map<String, Object> b = new LinkedHashMap<>();
        Map<String, Object> a = new LinkedHashMap<>();
        java.util.Set<String> keys = new java.util.LinkedHashSet<>(before.keySet());
        keys.addAll(after.keySet());
        for (String k : keys) {
            Object was = before.get(k);
            Object now = after.get(k);
            if (!sameValue(was, now)) {
                b.put(k, was);
                a.put(k, now);
            }
        }
        if (a.isEmpty()) return;
        saveAudit(action, partnerId, AuditJson.object(b), AuditJson.object(a));
    }

    /** То же, но без сравнения: например, документ добавлен (before = null). */
    public void recordEvent(String action, UUID partnerId, Map<String, ?> before, Map<String, ?> after) {
        saveAudit(action, partnerId,
                before == null ? null : AuditJson.object(before),
                after == null ? null : AuditJson.object(after));
    }

    private static boolean sameValue(Object a, Object b) {
        if (a instanceof java.math.BigDecimal x && b instanceof java.math.BigDecimal y) return x.compareTo(y) == 0;
        return java.util.Objects.equals(a, b);
    }

    private static String lowerOrNull(String s) {
        String v = blankToNull(s);
        return v == null ? null : v.toLowerCase(Locale.ROOT);
    }

    /**
     * Привязать владельца, созданного в auth-service. Повтор с тем же
     * аккаунтом ничего не ломает; чужой аккаунт (уже владелец другого
     * заведения) — конфликт, иначе вход открыл бы не то заведение.
     */
    public Partner attachOwner(UUID id, UUID ownerKeycloakUserId, String email) {
        Partner p = byId(id);
        repo.findByKeycloakUserId(ownerKeycloakUserId)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw new ConflictException("Этот аккаунт уже владелец заведения «" + other.getName() + "»");
                });
        p.setKeycloakUserId(ownerKeycloakUserId);
        if (email != null && !email.isBlank()) p.setOwnerEmail(email.trim().toLowerCase(Locale.ROOT));
        recordAudit("PARTNER_OWNER_SET", p, p.getStatus(), null);
        return p;
    }

    /** Slug категории для админской карточки: форма редактирования работает со slug. */
    @Transactional(readOnly = true)
    public String categorySlugOf(Partner p) {
        if (p.getCategoryId() == null) return null;
        return cuisineCategories.findById(p.getCategoryId()).map(CuisineCategory::getSlug).orElse(null);
    }

    /**
     * Публичный номер заведения.
     *
     * <p>Колонка foodsave_id — varchar(20), а полный System.currentTimeMillis()
     * с префиксом даёт 21 символ и падает на вставке. Берём младшие девять
     * цифр: они меняются каждую секунду, коллизий на нашем потоке не бывает.</p>
     */
    private static String nextFoodsaveId() {
        return "FS-KZ-P-" + (System.currentTimeMillis() % 1_000_000_000L);
    }

    /**
     * The admin picker uses platform_categories, while the partner row still
     * has a foreign key to the legacy categories table. Materialise a matching
     * legacy establishment category once so both old public filters and the
     * new admin catalogue stay usable.
     */
    private UUID resolveCategoryId(UUID id) {
        if (id == null) return null;
        if (cuisineCategories.existsById(id)) return id;

        PlatformCategory platform = platformCategories.findById(id)
                .orElseThrow(() -> new NotFoundException("Category", id.toString()));
        if (!PlatformCategory.Kind.ESTABLISHMENT.name().equals(platform.getKind())) {
            throw new kz.foodsave.shared.domain.exception.FoodSaveException("BAD_REQUEST",
                    "A partner must use an ESTABLISHMENT category");
        }
        // The stable platform id avoids slug collisions between Cyrillic names
        // while still making repeated creates reuse the same legacy category.
        String slug = "platform-" + platform.getId();
        CuisineCategory legacy = cuisineCategories.findBySlug(slug)
                .orElseGet(() -> cuisineCategories.save(new CuisineCategory(slug,
                        platform.getNameRu(), platform.getNameKz(), platform.getNameEn(),
                        platform.getIconUrl(), 0, null)));
        return legacy.getId();
    }

    /**
     * Новая админская форма работает с теми же slug, что и каталог покупателя.
     * UUID оставлен для старых клиентов, slug имеет приоритет для новых.
     */
    private UUID resolveCategoryId(UUID id, String slug) {
        if (slug != null && !slug.isBlank()) {
            CuisineCategory category = cuisineCategories.findBySlug(slug.trim())
                    .orElseThrow(() -> new NotFoundException("Category", slug));
            if (!"ESTABLISHMENT".equalsIgnoreCase(category.getKind())) {
                throw new kz.foodsave.shared.domain.exception.FoodSaveException("BAD_REQUEST",
                        "A partner must use an ESTABLISHMENT category");
            }
            return category.getId();
        }
        return resolveCategoryId(id);
    }

    @Transactional(readOnly = true)
    public java.util.List<kz.foodsave.shared.domain.audit.AuditLog> auditOf(UUID partnerId) {
        return auditLog.findTop50ByResourceIdOrderByCreatedAtDesc(partnerId);
    }

    /**
     * Журнал по заведению вместе с before_data / after_data.
     *
     * <p>У общего {@link AuditLog} нет геттеров для этих колонок, и Jackson их
     * не отдавал — в админке было видно только «что сделали», но не «что было
     * и что стало». Читаем колонки нативно, jsonb приводим к тексту: это уже
     * валидный JSON, наружу он уходит как есть (объектом, не строкой).</p>
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<PartnerDtos.AuditEntry> auditEntriesOf(UUID partnerId, int limit) {
        List<Object[]> rows = em.createNativeQuery("""
                        SELECT CAST(a.id AS varchar), CAST(a.actor_user_id AS varchar), a.actor_role, a.action,
                               a.resource_type, CAST(a.resource_id AS varchar), a.success, a.created_at,
                               CAST(a.before_data AS text), CAST(a.after_data AS text)
                        FROM partners.audit_log a
                        WHERE a.resource_id = :id
                        ORDER BY a.created_at DESC
                        LIMIT :limit""")
                .setParameter("id", partnerId)
                .setParameter("limit", Math.max(1, Math.min(limit, 500)))
                .getResultList();
        List<PartnerDtos.AuditEntry> out = new java.util.ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new PartnerDtos.AuditEntry(
                    uuidOrNull(r[0]), uuidOrNull(r[1]), (String) r[2], (String) r[3], (String) r[4],
                    uuidOrNull(r[5]), Boolean.TRUE.equals(r[6]), toInstant(r[7]),
                    (String) r[8], (String) r[9]));
        }
        return out;
    }

    private static UUID uuidOrNull(Object v) {
        return v == null ? null : UUID.fromString(v.toString());
    }

    /** timestamptz из нативного запроса: в зависимости от версии Hibernate — Instant, OffsetDateTime или Timestamp. */
    static java.time.Instant toInstant(Object v) {
        if (v == null) return null;
        if (v instanceof java.time.Instant i) return i;
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        if (v instanceof java.time.ZonedDateTime z) return z.toInstant();
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof java.time.LocalDateTime l) return l.toInstant(java.time.ZoneOffset.UTC);
        if (v instanceof java.util.Date d) return d.toInstant();
        return java.time.Instant.parse(v.toString());
    }

    @Transactional(readOnly = true)
    public Partner byId(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("Partner", id.toString()));
    }

    @Transactional(readOnly = true)
    public Partner byKeycloakId(UUID keycloakUserId) {
        return repo.findByKeycloakUserId(keycloakUserId)
                // В partners.keycloak_user_id записан только владелец. Сотрудники и
                // второй владелец привязаны к заведению клеймом partner_id — его
                // выставляет админ в Keycloak, сам пользователь поменять не может.
                .or(() -> SecurityUtils.currentKeycloakId()
                        .filter(keycloakUserId.toString()::equals)
                        .flatMap(me -> SecurityUtils.currentPartnerId())
                        .map(UUID::fromString)
                        .flatMap(repo::findById))
                .orElseThrow(() -> new NotFoundException("Partner", "kc=" + keycloakUserId));
    }

    public Partner update(UUID keycloakUserId, PartnerDtos.UpdateRequest req) {
        Partner p = byKeycloakId(keycloakUserId);
        if (req.name() != null) p.setName(req.name());
        if (req.address() != null) p.setAddress(req.address());
        if (req.latitude() != null) p.setLatitude(req.latitude());
        if (req.longitude() != null) p.setLongitude(req.longitude());
        if (req.posType() != null) p.setPosType(req.posType());
        if (req.coverUrl() != null) p.setCoverUrl(req.coverUrl().isBlank() ? null : req.coverUrl());
        if (req.logoUrl() != null) p.setLogoUrl(req.logoUrl().isBlank() ? null : req.logoUrl());
        if (req.photoUrls() != null) p.setPhotoUrls(req.photoUrls());
        if (req.mainFoodCategory() != null) p.setMainFoodCategory(dishSlugOrNull(req.mainFoodCategory()));
        return p;
    }

    /** Основная категория еды: пустая строка — убрать, иначе слаг видимой DISH-категории каталога. */
    private String dishSlugOrNull(String slug) {
        if (slug.isBlank()) return null;
        CuisineCategory category = cuisineCategories.findBySlug(slug.trim())
                .filter(c -> "DISH".equalsIgnoreCase(c.getKind()) && !c.isHidden())
                .orElseThrow(() -> new NotFoundException("Category", slug));
        return category.getSlug();
    }

    public Partner approve(UUID partnerId) {
        Partner p = byId(partnerId);
        PartnerStatus before = p.getStatus();
        p.approve();
        events.publish(
                RabbitExchanges.PARTNER_EVENTS,
                RabbitExchanges.Routing.PARTNER_APPROVED,
                new PartnerApprovedEvent(p.getId().toString(), p.getFoodsaveId(),
                        p.getName(), null, p.getLocale()),
                "PARTNER_APPROVED"
        );
        recordAudit("PARTNER_APPROVE", p, before, null);
        return p;
    }

    public Partner reject(UUID partnerId, String reason) {
        Partner p = byId(partnerId);
        PartnerStatus before = p.getStatus();
        p.reject(reason);
        recordAudit("PARTNER_REJECT", p, before, reason);
        return p;
    }

    public Partner suspend(UUID partnerId) {
        return suspend(partnerId, null);
    }

    /** Блокировка с необязательной причиной — причина уходит в аудит. */
    public Partner suspend(UUID partnerId, String reason) {
        Partner p = byId(partnerId);
        PartnerStatus before = p.getStatus();
        p.suspend();
        recordAudit("PARTNER_SUSPEND", p, before, blankToNull(reason));
        return p;
    }

    /**
     * Снять блокировку. Только из SUSPENDED: заведение уже проходило модерацию,
     * поэтому PARTNER_APPROVED (приветственное письмо, онбординг) не публикуем.
     */
    public Partner resume(UUID partnerId, String reason) {
        Partner p = byId(partnerId);
        PartnerStatus before = p.getStatus();
        if (before != PartnerStatus.SUSPENDED) {
            throw new ConflictException("Снять блокировку можно только с заблокированного заведения, сейчас: " + before);
        }
        p.resume();
        recordAudit("PARTNER_RESUME", p, before, blankToNull(reason));
        return p;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private void recordAudit(String action, Partner p, PartnerStatus before, String reason) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", String.valueOf(p.getStatus()));
        if (reason != null) after.put("reason", reason);
        saveAudit(action, p.getId(), AuditJson.object(Map.of("status", String.valueOf(before))), AuditJson.object(after));
    }

    private void saveAudit(String action, UUID partnerId, String beforeJson, String afterJson) {
        UUID actor = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        auditLog.save(new AuditLog(
                actor, "ADMIN", action,
                "Partner", partnerId,
                beforeJson, afterJson,
                null, null, true
        ));
    }

    @Transactional(readOnly = true)
    public Page<Partner> listByStatus(PartnerStatus status, Pageable pageable) {
        return repo.findByStatus(status, pageable);
    }

    /**
     * Админский список с фильтрами. Любой фильтр необязателен.
     *
     * @param statuses     пусто — все статусы
     * @param q            подстрока в названии, FoodSave ID или адресе, без учёта регистра
     * @param cityId       город
     * @param categorySlug вид заведения: основная категория карточки или одна из partner_categories
     */
    @Transactional(readOnly = true)
    public Page<Partner> searchForAdmin(java.util.Set<PartnerStatus> statuses, String q, UUID cityId,
                                        String categorySlug, Pageable pageable) {
        List<org.springframework.data.jpa.domain.Specification<Partner>> parts = new java.util.ArrayList<>();
        if (statuses != null && !statuses.isEmpty()) {
            parts.add((root, query, cb) -> root.get("status").in(statuses));
        }
        if (cityId != null) {
            parts.add((root, query, cb) -> cb.equal(root.get("cityId"), cityId));
        }
        String needle = blankToNull(q);
        if (needle != null) {
            String like = "%" + needle.toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            parts.add((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.<String>get("name")), like, '\\'),
                    cb.like(cb.lower(root.<String>get("foodsaveId")), like, '\\'),
                    cb.like(cb.lower(cb.coalesce(root.<String>get("address"), "")), like, '\\')));
        }
        String slug = blankToNull(categorySlug);
        if (slug != null) {
            UUID categoryId = cuisineCategories.findBySlug(slug).map(CuisineCategory::getId).orElse(null);
            List<UUID> extra = partnerIdsWithCategory(slug);
            if (categoryId == null && extra.isEmpty()) {
                return Page.empty(pageable);
            }
            parts.add((root, query, cb) -> {
                var byPrimary = categoryId == null ? cb.disjunction() : cb.equal(root.get("categoryId"), categoryId);
                return extra.isEmpty() ? byPrimary : cb.or(byPrimary, root.get("id").in(extra));
            });
        }
        Pageable paging = pageable.getSort().isSorted()
                ? pageable
                : org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"));
        return repo.findAll(org.springframework.data.jpa.domain.Specification.allOf(parts), paging);
    }

    /** Дополнительные виды заведения (partner_categories) — витрина фильтрует по ним же. */
    @SuppressWarnings("unchecked")
    private List<UUID> partnerIdsWithCategory(String slug) {
        List<Object> rows = em.createNativeQuery(
                        "SELECT CAST(pc.partner_id AS varchar) FROM partners.partner_categories pc WHERE pc.category_slug = :slug")
                .setParameter("slug", slug).getResultList();
        return rows.stream().map(r -> UUID.fromString(r.toString())).toList();
    }

    /** Slug и русское название основной категории для строк списка — одним запросом на страницу. */
    @Transactional(readOnly = true)
    public java.util.Map<UUID, CuisineCategory> categoriesOf(java.util.Collection<Partner> page) {
        var ids = page.stream().map(Partner::getCategoryId).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        if (ids.isEmpty()) return java.util.Map.of();
        java.util.Map<UUID, CuisineCategory> out = new java.util.HashMap<>();
        cuisineCategories.findAllById(ids).forEach(c -> out.put(c.getId(), c));
        return out;
    }

    /** Названия городов (partners.cities, отдельной сущности нет) — одним запросом на страницу. */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public java.util.Map<UUID, String> cityNamesOf(java.util.Collection<Partner> page) {
        var ids = page.stream().map(Partner::getCityId).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        if (ids.isEmpty()) return java.util.Map.of();
        List<Object[]> rows = em.createNativeQuery(
                        "SELECT CAST(c.id AS varchar), c.name FROM partners.cities c WHERE c.id IN (:ids)")
                .setParameter("ids", ids).getResultList();
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        for (Object[] r : rows) out.put(UUID.fromString(r[0].toString()), (String) r[1]);
        return out;
    }

    @Transactional(readOnly = true)
    public List<Partner> findActiveByCity(UUID cityId) {
        return repo.findByCityIdAndStatus(cityId, PartnerStatus.ACTIVE);
    }

    /** Все активные заведения платформы (до 5000) — для фоновых проверок админки. */
    @Transactional(readOnly = true)
    public List<Partner> findAllActive() {
        return repo.findByStatus(PartnerStatus.ACTIVE, org.springframework.data.domain.PageRequest.of(0, 5000)).getContent();
    }

    private String uniqueSlug(String name) {
        String base = Normalizer.normalize(name, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        if (base.isEmpty()) base = "partner";
        String candidate = base;
        int suffix = 1;
        while (repo.findBySlug(candidate).isPresent()) {
            candidate = base + "-" + (++suffix);
        }
        return candidate;
    }
}
