package kz.foodsave.userservice.application;

import jakarta.persistence.EntityManager;
import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.domain.TrustScoreLog;
import kz.foodsave.userservice.domain.TrustScoreLogRepository;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import kz.foodsave.userservice.grpc.AuthAccountClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Правка профиля покупателя администратором и сброс рейтинга доверия.
 *
 * <p>Имя, телефон и email — ещё и данные входа в Keycloak, поэтому они сначала
 * уходят в auth-service и сохраняются здесь, только если Keycloak их принял.
 * Каждое изменение — запись в users.audit_log: кто, что было, что стало, почему.</p>
 */
@Service
public class UserAdminEditService {

    private static final Logger log = LoggerFactory.getLogger(UserAdminEditService.class);

    /** Начальный рейтинг доверия нового покупателя (UserAccount.trustScore). */
    public static final int DEFAULT_TRUST = 80;

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Set<String> LOCALES = Set.of("ru", "kk", "en");

    private final UserAccountRepository users;
    private final AuditLogRepository audit;
    private final TrustScoreLogRepository trustLog;
    private final AuthAccountClient auth;
    private final EntityManager em;

    public UserAdminEditService(UserAccountRepository users, AuditLogRepository audit,
                                TrustScoreLogRepository trustLog, AuthAccountClient auth, EntityManager em) {
        this.users = users;
        this.audit = audit;
        this.trustLog = trustLog;
        this.auth = auth;
        this.em = em;
    }

    /** null — поле не менять; пустая строка у email — убрать email. */
    public record ProfileEdit(String firstName, String lastName, String phone, String email,
                              UUID cityId, String locale, String reason) {}

    @Transactional
    public UserAccount edit(UUID id, ProfileEdit req) {
        String reason = req.reason() == null ? "" : req.reason().trim();
        if (reason.length() < 3) throw new FoodSaveException("VALIDATION_ERROR", "Укажите причину изменения");
        UserAccount u = find(id);
        if (u.getDeletedAt() != null) throw new ConflictException("USER_DELETED", "Аккаунт удалён");

        Map<String, Object> before = snapshot(u);

        String firstName = req.firstName() == null ? u.getFirstName() : blankToNull(req.firstName(), 100, "firstName");
        String lastName = req.lastName() == null ? u.getLastName() : blankToNull(req.lastName(), 100, "lastName");
        String phone = req.phone() == null ? u.getPhone() : phone(req.phone());
        String email = req.email() == null ? u.getEmail() : email(req.email());
        String locale = req.locale() == null ? u.getLocale() : locale(req.locale());
        UUID cityId = req.cityId() == null ? u.getLastCityId() : req.cityId();

        boolean nameChanged = !Objects.equals(firstName, u.getFirstName()) || !Objects.equals(lastName, u.getLastName());
        boolean phoneChanged = !Objects.equals(phone, u.getPhone());
        boolean emailChanged = !Objects.equals(email == null ? null : email.toLowerCase(Locale.ROOT),
                u.getEmail() == null ? null : u.getEmail().toLowerCase(Locale.ROOT));
        if (phoneChanged && phone == null) throw new FoodSaveException("VALIDATION_ERROR", "Телефон нельзя удалить — по нему покупатель входит");
        if (emailChanged && email == null && u.getEmail() != null) {
            throw new FoodSaveException("VALIDATION_ERROR", "Email нельзя удалить — на него приходит код входа");
        }
        if (phoneChanged && users.findAllByPhone(phone).stream().anyMatch(o -> !o.getId().equals(u.getId()) && o.isPhoneVerified())) {
            throw new ConflictException("PHONE_TAKEN", "Этот телефон уже у другого покупателя");
        }
        if (emailChanged && email != null && emailTaken(email, u.getId())) {
            throw new ConflictException("EMAIL_TAKEN", "Этот email уже у другого покупателя");
        }

        // Сначала Keycloak: если он не примет контакты, профиль не трогаем.
        if (nameChanged || phoneChanged || emailChanged) {
            auth.updateCustomer(u.getKeycloakId().toString(),
                    nameChanged ? firstName : null, nameChanged ? lastName : null,
                    emailChanged ? email : null, phoneChanged ? phone : null, u.getPhone());
        }

        if (!Objects.equals(firstName, u.getFirstName())) u.setFirstName(firstName);
        if (!Objects.equals(lastName, u.getLastName())) u.setLastName(lastName);
        if (phoneChanged) u.setPhone(phone);
        if (emailChanged) u.setEmail(email);
        if (!Objects.equals(locale, u.getLocale())) u.setLocale(locale);
        if (!Objects.equals(cityId, u.getLastCityId())) {
            u.assignCity(cityId);
            u.touch();
        }

        Map<String, Object> after = snapshot(u);
        if (before.equals(after)) return u;
        Map<String, Object> b = new LinkedHashMap<>();
        Map<String, Object> a = new LinkedHashMap<>();
        for (String k : after.keySet()) {
            if (!Objects.equals(before.get(k), after.get(k))) {
                b.put(k, before.get(k));
                a.put(k, after.get(k));
            }
        }
        a.put("reason", reason);
        record("USER_PROFILE_UPDATE", u, json(b), json(a));
        log.info("user {} profile edited by admin: {}", u.getId(), a.keySet());
        return u;
    }

    /** Вернуть рейтинг доверия к начальному; clearRestriction — ещё и снять ограничение броней по сроку. */
    @Transactional
    public UserAccount resetTrust(UUID id, String reason, boolean clearRestriction) {
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 3) throw new FoodSaveException("VALIDATION_ERROR", "Укажите причину сброса");
        UserAccount u = find(id);
        if (u.getDeletedAt() != null) throw new ConflictException("USER_DELETED", "Аккаунт удалён");
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("trustScore", u.getTrustScore());
        before.put("restrictedUntil", u.getRestrictedUntil() == null ? null : u.getRestrictedUntil().toString());
        int delta = DEFAULT_TRUST - u.getTrustScore();
        if (delta != 0) u.adjustTrust(delta);
        if (clearRestriction && u.getRestrictedUntil() != null) u.restrictUntil(null);
        trustLog.save(new TrustScoreLog(u.getKeycloakId(), null, delta, "ADMIN_RESET", u.getTrustScore()));
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("trustScore", u.getTrustScore());
        after.put("restrictedUntil", u.getRestrictedUntil() == null ? null : u.getRestrictedUntil().toString());
        after.put("reason", why);
        record("USER_TRUST_RESET", u, json(before), json(after));
        return u;
    }

    /** Действие без изменения полей (например, «завершить все сессии») — только запись в журнал. */
    @Transactional
    public void recordAction(UUID id, String action, String reason) {
        UserAccount u = find(id);
        Map<String, Object> after = new LinkedHashMap<>();
        if (reason != null && !reason.isBlank()) after.put("reason", reason.trim());
        record(action, u, null, after.isEmpty() ? null : json(after));
    }

    public UserAccount find(UUID id) {
        return users.findById(id)
                .or(() -> users.findByKeycloakId(id))
                .orElseThrow(() -> new NotFoundException("User", id.toString()));
    }

    private boolean emailTaken(String email, UUID exceptId) {
        Long n = em.createQuery("SELECT COUNT(u) FROM UserAccount u WHERE LOWER(u.email) = :e AND u.id <> :id", Long.class)
                .setParameter("e", email.toLowerCase(Locale.ROOT))
                .setParameter("id", exceptId)
                .getSingleResult();
        return n != null && n > 0;
    }

    private void record(String action, UserAccount u, String before, String after) {
        UUID actor = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        String role = SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN"
                : SecurityUtils.hasRole("ADMIN") ? "ADMIN" : "SUPPORT_MANAGER";
        audit.save(new AuditLog(actor, role, action, "User", u.getId(), before, after, null, null, true));
    }

    private static Map<String, Object> snapshot(UserAccount u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("firstName", u.getFirstName());
        m.put("lastName", u.getLastName());
        m.put("phone", u.getPhone());
        m.put("email", u.getEmail());
        m.put("cityId", u.getLastCityId() == null ? null : u.getLastCityId().toString());
        m.put("locale", u.getLocale());
        return m;
    }

    /** JSON-строка в кавычках с экранированием. */
    public static String quote(String s) { return UserModerationService.json(s); }

    static String json(Map<String, Object> m) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : m.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(UserModerationService.json(e.getKey())).append(':');
            Object v = e.getValue();
            if (v == null) sb.append("null");
            else if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append(UserModerationService.json(v.toString()));
        }
        return sb.append('}').toString();
    }

    private static String blankToNull(String raw, int max, String field) {
        String v = raw.trim();
        if (v.length() > max) throw new FoodSaveException("VALIDATION_ERROR", field + " is too long");
        return v.isEmpty() ? null : v;
    }

    /** Телефон к виду логина: +7XXXXXXXXXX (8/7 и 10 цифр — тоже казахстанский номер). */
    static String phone(String raw) {
        String digits = raw.replaceAll("\\D", "");
        if (digits.isEmpty()) return null;
        if (digits.length() == 11 && (digits.startsWith("8") || digits.startsWith("7"))) return "+7" + digits.substring(1);
        if (digits.length() == 10) return "+7" + digits;
        if (raw.trim().startsWith("+") && digits.length() >= 10 && digits.length() <= 15) return "+" + digits;
        throw new FoodSaveException("BAD_PHONE", "Неверный формат телефона — укажите номер вида +7 700 000 00 00");
    }

    static String email(String raw) {
        String v = raw.trim().toLowerCase(Locale.ROOT);
        if (v.isEmpty()) return null;
        if (v.length() > 255 || !EMAIL.matcher(v).matches()) throw new FoodSaveException("VALIDATION_ERROR", "Неверный email");
        return v;
    }

    static String locale(String raw) {
        String v = raw.trim().toLowerCase(Locale.ROOT);
        if (v.equals("kz")) v = "kk";
        if (!LOCALES.contains(v)) throw new FoodSaveException("VALIDATION_ERROR", "Язык: ru, kk или en");
        return v;
    }
}
