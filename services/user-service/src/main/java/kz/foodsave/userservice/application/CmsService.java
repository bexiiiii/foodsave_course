package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.domain.CmsContent;
import kz.foodsave.userservice.domain.CmsContentHistory;
import kz.foodsave.userservice.domain.CmsContentHistoryRepository;
import kz.foodsave.userservice.domain.CmsContentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** CMS-контент (privacy/terms/help/faq). */
@Service
@Transactional
public class CmsService {

    private static final String DEFAULT_LOCALE = "ru";

    /**
     * Юридические документы: короткий адрес страницы /legal/{slug} → ключ в CMS.
     * Порядок — порядок в меню страницы и в админке.
     */
    public record LegalDoc(String slug, String key, String title, String audience) {}

    public static final List<LegalDoc> LEGAL_DOCS = List.of(
            new LegalDoc("terms", "terms-of-use", "Пользовательское соглашение", "CUSTOMER"),
            new LegalDoc("privacy", "privacy-policy", "Политика конфиденциальности", "ALL"),
            new LegalDoc("rules", "acceptable-use", "Правила использования", "CUSTOMER"),
            new LegalDoc("offer", "public-offer", "Публичная оферта", "CUSTOMER"),
            new LegalDoc("partner-terms", "partner-terms", "Условия для заведений", "PARTNER"));

    private final CmsContentRepository repo;
    private final CmsContentHistoryRepository history;
    private final AuditLogRepository audit;

    public CmsService(CmsContentRepository repo, CmsContentHistoryRepository history, AuditLogRepository audit) {
        this.repo = repo;
        this.history = history;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public CmsContent get(String key, String locale) {
        String loc = (locale == null || locale.isBlank()) ? DEFAULT_LOCALE : locale;
        return repo.findByContentKeyAndLocale(key, loc)
                .or(() -> repo.findByContentKeyAndLocale(key, DEFAULT_LOCALE))
                .orElseThrow(() -> new NotFoundException("CmsContent", key + "/" + loc));
    }

    /** Есть ли документ хоть на каком-то языке — для меню юридических страниц. */
    @Transactional(readOnly = true)
    public boolean exists(String key) {
        return repo.findByContentKeyAndLocale(key, DEFAULT_LOCALE).isPresent();
    }

    public CmsContent upsert(String key, String locale, String title, String body, UUID by) {
        return upsert(key, locale, title, body, by, null, null);
    }

    /**
     * Опубликовать редакцию.
     *
     * @param expectedVersion версия, которую админ открыл в редакторе; если документ
     *                        за это время опубликовал кто-то другой — 409, чтобы
     *                        не затереть чужую правку молча. null — без проверки.
     */
    public CmsContent upsert(String key, String locale, String title, String body, UUID by,
                             String byName, Integer expectedVersion) {
        String loc = (locale == null || locale.isBlank()) ? DEFAULT_LOCALE : locale;
        CmsContent c = repo.findByContentKeyAndLocale(key, loc).orElse(null);
        int before = c == null ? 0 : c.getVersion();
        if (expectedVersion != null && expectedVersion != before) {
            throw new ConflictException("CMS_VERSION_CONFLICT",
                    "Документ уже обновили (версия " + before + "). Обновите страницу и повторите правку.");
        }
        if (c == null) {
            c = new CmsContent(key, loc, title, body, by, byName);
        } else {
            // Редакция из миграции в историю не попадала — сохраняем её перед первой правкой.
            if (!history.existsByContentId(c.getId())) history.save(CmsContentHistory.of(c));
            c.update(title, body, by, byName);
        }
        CmsContent saved = repo.save(c);
        history.save(CmsContentHistory.of(saved));
        String role = SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN" : "ADMIN";
        audit.save(new AuditLog(by, role, "CMS_CONTENT_PUBLISHED", "CmsContent", saved.getId(),
                "{\"version\":" + before + "}",
                "{\"key\":\"" + key.replace("\"", "") + "\",\"locale\":\"" + loc.replace("\"", "")
                        + "\",\"version\":" + saved.getVersion() + "}",
                null, null, true));
        return saved;
    }

    /** Все документы на всех языках — для админки. */
    @Transactional(readOnly = true)
    public List<CmsContent> all() {
        return repo.findAll().stream()
                .sorted(Comparator.comparing(CmsContent::getContentKey).thenComparing(CmsContent::getLocale))
                .toList();
    }

    /** Опубликованные редакции документа, новые сверху. */
    @Transactional(readOnly = true)
    public List<CmsContentHistory> history(String key, String locale) {
        String loc = (locale == null || locale.isBlank()) ? DEFAULT_LOCALE : locale;
        return history.findByContentKeyAndLocaleOrderByVersionDesc(key, loc);
    }
}
