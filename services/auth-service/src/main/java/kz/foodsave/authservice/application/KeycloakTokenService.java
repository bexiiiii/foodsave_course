package kz.foodsave.authservice.application;

import jakarta.ws.rs.core.Response;
import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.config.AuthProperties;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.ConflictException;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;

@Service
public class KeycloakTokenService {

    /**
     * Приложение держит вход неделями, а обычная сессия Keycloak живёт
     * ssoSessionMaxLifespan (8 часов) — после этого refresh отклоняется и
     * человека выкидывает. offline_access переводит refresh в offline-режим:
     * он живёт по offlineSessionIdleTimeout (30 дней).
     */
    private static final String OFFLINE_SCOPE = "openid offline_access";


    private static final Logger log = LoggerFactory.getLogger(KeycloakTokenService.class);
    private static final SecureRandom RNG = new SecureRandom();

    private final Keycloak admin;
    private final WebClient webClient;
    private final AuthProperties props;

    public KeycloakTokenService(Keycloak admin, WebClient keycloakWebClient, AuthProperties props) {
        this.admin = admin;
        this.webClient = keycloakWebClient;
        this.props = props;
    }

    /** Профили user-service: нужен, чтобы отмена удаления вернула и профиль, и учётку вместе. */
    private kz.foodsave.authservice.grpc.UserProvisioningClient profiles;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProfiles(kz.foodsave.authservice.grpc.UserProvisioningClient profiles) {
        this.profiles = profiles;
    }

    /** Get-or-create Keycloak user for the given verified phone/email, return user UUID. */
    public String ensureUserByPhone(String phone, String email) {
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        List<UserRepresentation> existing = users.searchByUsername(phone, true);
        if (!existing.isEmpty()) {
            UserRepresentation user = existing.get(0);
            if (user.getEmail() != null && !user.getEmail().equalsIgnoreCase(email)) {
                throw new FoodSaveException("OTP_EMAIL_MISMATCH", "Phone number belongs to another email");
            }
            if (user.getEmail() == null) {
                // Код уходит на почту, которую указал сам входящий (SMS отключены). Привязывать её
                // к существующему аккаунту без почты нельзя: зная чужой номер, можно было войти в
                // чужой аккаунт со своей почтой. Таких аккаунтов сейчас нет — новые не допускаем.
                throw new FoodSaveException("OTP_ACCOUNT_HAS_NO_EMAIL",
                        "У аккаунта с этим номером нет почты. Войдите другим способом или напишите в поддержку");
            }
            ensureCustomerRole(user.getId());
            return user.getId();
        }
        UserRepresentation u = new UserRepresentation();
        u.setUsername(phone);
        u.setEnabled(true);
        u.setEmail(email);
        u.setEmailVerified(true);
        // Keycloak's profile policy requires a complete name even for OTP-only sign-up.
        u.setFirstName("FoodSave");
        u.setLastName("User");
        u.setAttributes(Map.of(
                "phone_verified", List.of("true"),
                "locale", List.of("ru")
        ));
        u.setRealmRoles(List.of("CUSTOMER"));

        try (Response r = users.create(u)) {
            if (r.getStatus() != 201) {
                throw createFailed("user", r);
            }
            String location = r.getHeaderString("Location");
            String id = location.substring(location.lastIndexOf('/') + 1);
            ensureCustomerRole(id);

            log.info("Created Keycloak user for phone {} → {}", phone, id);
            return id;
        }
    }

    /**
     * Get-or-create Keycloak user federated from a social provider (Google/Apple).
     * email — verified email из провайдерского id_token, providerSub — стабильный sub,
     * provider — "google" | "apple". Возвращает Keycloak user UUID.
     */
    public String ensureUserBySocial(String provider, String providerSub, String email,
                                     String firstName, String lastName) {
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        String username = (email != null && !email.isBlank()) ? email : provider + ":" + providerSub;

        List<UserRepresentation> existing = users.searchByUsername(username, true);
        if (!existing.isEmpty()) {
            ensureCustomerRole(existing.get(0).getId());
            return existing.get(0).getId();
        }
        if (email != null && !email.isBlank()) {
            List<UserRepresentation> byEmail = users.searchByEmail(email, true);
            if (!byEmail.isEmpty()) {
                ensureCustomerRole(byEmail.get(0).getId());
                return byEmail.get(0).getId();
            }
        }

        UserRepresentation u = new UserRepresentation();
        u.setUsername(username);
        u.setEnabled(true);
        u.setEmail(email);
        u.setEmailVerified(email != null);
        u.setFirstName(personName(firstName, "FoodSave"));
        u.setLastName(personName(lastName, "User"));
        u.setAttributes(Map.of(
                "social_provider", List.of(provider),
                "social_sub", List.of(providerSub),
                "locale", List.of("ru")
        ));
        u.setRealmRoles(List.of("CUSTOMER"));

        try (Response r = users.create(u)) {
            if (r.getStatus() != 201) {
                throw createFailed("social user", r);
            }
            String location = r.getHeaderString("Location");
            String id = location.substring(location.lastIndexOf('/') + 1);
            ensureCustomerRole(id);
            log.info("Created Keycloak user from {} login → {}", provider, id);
            return id;
        }
    }

    private void ensureCustomerRole(String userId) {
        var realm = admin.realm(props.keycloak().realm());
        RoleRepresentation customerRole = realm.roles().get("CUSTOMER").toRepresentation();
        realm.users().get(userId).roles().realmLevel().add(List.of(customerRole));
    }

    /**
     * Учётная запись владельца создаётся администратором уже подтверждённой.
     * Пароль передаётся только в Keycloak и никогда не попадает в БД партнёра
     * или в HTTP-ответ.
     */
    public String createPartnerOwner(String email, String password, String firstName,
                                     String lastName, String phone, String locale) {
        return createPartnerOwner(email, password, firstName, lastName, phone, locale, null);
    }

    /**
     * То же, но сразу привязывает владельца к заведению: атрибут {@code partner_id}
     * попадает в JWT, без него партнёрское приложение не пускает дальше входа.
     *
     * <p>Повтор безопасен: если аккаунт с этим email уже владелец этого же
     * заведения (прошлая попытка упала на привязке), возвращается тот же id
     * без смены пароля и ролей — дубликат не создаётся.</p>
     */
    public String createPartnerOwner(String email, String password, String firstName,
                                     String lastName, String phone, String locale, String partnerId) {
        String login = email.trim().toLowerCase(Locale.ROOT);
        Optional<UserRepresentation> existing = findByEmail(login).or(() -> findByUsername(login));
        if (existing.isPresent()) {
            // Поиск отдаёт урезанное представление — атрибуты читаем из полного.
            UserRepresentation found = admin.realm(props.keycloak().realm()).users()
                    .get(existing.get().getId()).toRepresentation();
            // Повтор после сбоя привязки: аккаунт уже владелец этого заведения —
            // отдаём тот же id. Пароль и роли НЕ трогаем: иначе этим путём можно
            // было бы сбросить пароль чужого аккаунта или повысить сотрудника
            // (у него тот же partner_id) до владельца.
            if (partnerId != null && partnerId.equals(attribute(found, "partner_id"))
                    && hasRealmRole(found.getId(), "PARTNER")) {
                log.info("Partner owner {} already provisioned for partner {}", maskEmail(login), partnerId);
                return found.getId();
            }
            throw new ConflictException("Пользователь с таким email уже зарегистрирован");
        }
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        UserRepresentation user = new UserRepresentation();
        user.setUsername(login);
        user.setEmail(login);
        user.setEmailVerified(true);
        user.setEnabled(true);
        user.setFirstName(personName(firstName, "Владелец"));
        user.setLastName(personName(lastName, "FoodSave"));
        Map<String, List<String>> attributes = new java.util.HashMap<>();
        attributes.put("locale", List.of(locale == null || locale.isBlank() ? "ru" : locale));
        if (phone != null && !phone.isBlank()) attributes.put("phone", List.of(normalizePhone(phone)));
        if (partnerId != null) attributes.put("partner_id", List.of(partnerId));
        user.setAttributes(attributes);
        String userId;
        try (Response response = users.create(user)) {
            if (response.getStatus() == 409) {
                throw new ConflictException("Пользователь с таким email уже зарегистрирован");
            }
            if (response.getStatus() != 201) {
                throw createFailed("partner owner", response);
            }
            String location = response.getHeaderString("Location");
            userId = location.substring(location.lastIndexOf('/') + 1);
        }
        try {
            setPassword(userId, password);
            assignRoles(userId, List.of("PARTNER", "PARTNER_OWNER"));
            if (partnerId != null) ensurePartnerAttribute(userId, partnerId);
            log.info("Created partner owner {}", maskEmail(login));
            return userId;
        } catch (RuntimeException e) {
            try {
                users.delete(userId);
            } catch (RuntimeException cleanupError) {
                log.warn("Could not remove partner owner after a failed setup: {}", cleanupError.getMessage());
            }
            throw e;
        }
    }

    /** Атрибут выключенного аккаунта владельца, который ждёт решения по заявке заведения. */
    public static final String PENDING_APPLICATION_ATTR = "pending_partner_application";

    /**
     * Владелец из публичной заявки «Подключить заведение»: пароль он выбрал сам,
     * но войти сможет только после того, как администратор примет заявку
     * ({@link #activatePartnerOwner}). Пароль уходит только в Keycloak.
     */
    public String createPendingPartnerOwner(String email, String password, String firstName,
                                            String lastName, String phone, String locale,
                                            String applicationId) {
        String login = email.trim().toLowerCase(Locale.ROOT);
        if (findByEmail(login).or(() -> findByUsername(login)).isPresent()) {
            throw new ConflictException("Этот email уже зарегистрирован");
        }
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        UserRepresentation user = new UserRepresentation();
        user.setUsername(login);
        user.setEmail(login);
        user.setEmailVerified(false);
        user.setEnabled(false);
        user.setFirstName(personName(firstName, "Владелец"));
        user.setLastName(personName(lastName, "FoodSave"));
        Map<String, List<String>> attributes = new java.util.HashMap<>();
        attributes.put("locale", List.of(locale == null || locale.isBlank() ? "ru" : locale));
        if (phone != null && !phone.isBlank()) attributes.put("phone", List.of(normalizePhone(phone)));
        if (applicationId != null && !applicationId.isBlank()) {
            attributes.put(PENDING_APPLICATION_ATTR, List.of(applicationId));
        }
        user.setAttributes(attributes);
        String userId;
        try (Response response = users.create(user)) {
            if (response.getStatus() == 409) {
                throw new ConflictException("Этот email уже зарегистрирован");
            }
            if (response.getStatus() != 201) {
                throw createFailed("pending partner owner", response);
            }
            String location = response.getHeaderString("Location");
            userId = location.substring(location.lastIndexOf('/') + 1);
        }
        try {
            setPassword(userId, password);
            assignRoles(userId, List.of("PARTNER", "PARTNER_OWNER"));
            log.info("Created pending partner owner {} for application {}", maskEmail(login), applicationId);
            return userId;
        } catch (RuntimeException e) {
            try {
                users.delete(userId);
            } catch (RuntimeException cleanupError) {
                log.warn("Could not remove pending partner owner after a failed setup: {}", cleanupError.getMessage());
            }
            throw e;
        }
    }

    /**
     * Заявку приняли: привязываем заведение (partner_id в JWT), снимаем отметку
     * заявки и включаем вход. Повтор безопасен.
     *
     * @return email (логин) владельца
     */
    public String activatePartnerOwner(String userId, String partnerId) {
        ensurePartnerAttribute(userId, partnerId);
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u = resource.toRepresentation();
        if (u.getAttributes() != null && u.getAttributes().containsKey(PENDING_APPLICATION_ATTR)) {
            Map<String, List<String>> attrs = new java.util.HashMap<>(u.getAttributes());
            attrs.remove(PENDING_APPLICATION_ATTR);
            u.setAttributes(attrs);
        }
        u.setEnabled(true);
        // Почту не помечаем подтверждённой: владение адресом заявитель не
        // доказывал. Заявку проверяет администратор звонком, а письмо об
        // одобрении уходит на этот адрес — настоящий владелец его увидит.
        resource.update(u);
        log.info("Activated partner owner {} for partner {}", userId, partnerId);
        return u.getEmail();
    }

    /**
     * Заявку отклонили: удаляем аккаунт, но только если он всё ещё выключен и
     * помечен заявкой — живой аккаунт этим путём не удалить.
     *
     * @return email заявителя или null, если аккаунта уже нет
     */
    public String discardPendingPartnerOwner(String userId) {
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u;
        try {
            u = resource.toRepresentation();
        } catch (jakarta.ws.rs.NotFoundException e) {
            return null;
        }
        if (!looksPendingOwner(u)) {
            throw new FoodSaveException("NOT_PENDING_OWNER", "Аккаунт уже активен — удалить его по заявке нельзя");
        }
        String email = u.getEmail();
        resource.remove();
        log.info("Removed pending partner owner {}", userId);
        return email;
    }

    // ────────────────────────── сотрудники заведения ──────────────────────────

    /** Роли сотрудника, которыми управляет приглашение. PARTNER, CUSTOMER и админские не трогаем никогда. */
    static final List<String> STAFF_ROLES = List.of("PARTNER_MANAGER", "PARTNER_STAFF");

    /** Менеджер получает и PARTNER_STAFF: экраны сотрудника открыты и ему. */
    static List<String> staffRolesFor(String role) {
        String r = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        return switch (r) {
            case "PARTNER_MANAGER", "MANAGER" -> List.of("PARTNER_MANAGER", "PARTNER_STAFF");
            case "PARTNER_STAFF", "STAFF" -> List.of("PARTNER_STAFF");
            default -> throw new FoodSaveException("BAD_STAFF_ROLE", "Неизвестная роль сотрудника: " + role);
        };
    }

    /**
     * Аккаунт сотрудника по ссылке из письма-приглашения. Email подтверждён:
     * человек открыл ссылку, пришедшую на этот адрес. Существующий аккаунт
     * не трогаем — его владелец должен войти и принять приглашение сам.
     */
    public String createPartnerStaff(String email, String password, String firstName,
                                     String lastName, String partnerId, String role) {
        List<String> roles = staffRolesFor(role);
        String login = email.trim().toLowerCase(Locale.ROOT);
        if (findByEmail(login).or(() -> findByUsername(login)).isPresent()) {
            throw new ConflictException("Аккаунт с этим email уже есть — войдите");
        }
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        UserRepresentation user = new UserRepresentation();
        user.setUsername(login);
        user.setEmail(login);
        user.setEmailVerified(true);
        user.setEnabled(true);
        user.setFirstName(personName(firstName, "Сотрудник"));
        user.setLastName(personName(lastName, "FoodSave"));
        Map<String, List<String>> attributes = new java.util.HashMap<>();
        attributes.put("locale", List.of("ru"));
        attributes.put("partner_id", List.of(partnerId));
        user.setAttributes(attributes);
        String userId;
        try (Response response = users.create(user)) {
            if (response.getStatus() == 409) {
                throw new ConflictException("Аккаунт с этим email уже есть — войдите");
            }
            if (response.getStatus() != 201) {
                throw createFailed("partner staff", response);
            }
            String location = response.getHeaderString("Location");
            userId = location.substring(location.lastIndexOf('/') + 1);
        }
        try {
            setPassword(userId, password);
            assignRoles(userId, roles);
            ensurePartnerAttribute(userId, partnerId);
            log.info("Created partner staff {} for partner {}", maskEmail(login), partnerId);
            return userId;
        } catch (RuntimeException e) {
            try {
                users.delete(userId);
            } catch (RuntimeException cleanupError) {
                log.warn("Could not remove partner staff after a failed setup: {}", cleanupError.getMessage());
            }
            throw e;
        }
    }

    /**
     * Привязать аккаунт к заведению как сотрудника или сменить ему роль.
     * Роли сотрудника выставляются ровно под {@code role}: лишнюю снимаем.
     * Аккаунт другого заведения и аккаунт владельца молча не перепривязываем.
     */
    public void grantPartnerStaff(String userId, String partnerId, String role) {
        List<String> wanted = staffRolesFor(role);
        UserRepresentation u = existingUser(userId);
        String current = attribute(u, "partner_id");
        if (current != null && !current.equals(partnerId)) {
            throw new ConflictException("STAFF_OTHER_PARTNER", "Этот аккаунт уже привязан к другому заведению");
        }
        if (hasRealmRole(userId, "PARTNER")) {
            throw new ConflictException("STAFF_IS_OWNER",
                    "Это аккаунт владельца заведения — пригласите сотрудника на другой email");
        }
        ensurePartnerAttribute(userId, partnerId);
        assignRoles(userId, wanted);
        removeRealmRoles(userId, STAFF_ROLES.stream().filter(r -> !wanted.contains(r)).toList());
        log.info("Granted {} to keycloak user {} for partner {}", wanted, userId, partnerId);
    }

    /**
     * Отвязать сотрудника: снять partner_id и роли сотрудника, завершить все сессии,
     * чтобы старый токен с partner_id перестал работать при ближайшем обновлении.
     * Только если аккаунт привязан именно к этому заведению; удалённый аккаунт — не ошибка.
     */
    public void revokePartnerStaff(String userId, String partnerId) {
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u;
        try {
            u = resource.toRepresentation();
        } catch (jakarta.ws.rs.NotFoundException e) {
            log.info("Revoke partner staff: keycloak user {} is gone", userId);
            return;
        }
        String current = attribute(u, "partner_id");
        if (current != null && !current.equals(partnerId)) {
            throw new ConflictException("STAFF_OTHER_PARTNER", "Аккаунт привязан к другому заведению");
        }
        if (hasRealmRole(userId, "PARTNER")) {
            throw new ConflictException("STAFF_IS_OWNER", "Это аккаунт владельца — отвязать его как сотрудника нельзя");
        }
        if (current != null) {
            Map<String, List<String>> attrs = new java.util.HashMap<>(u.getAttributes());
            attrs.remove("partner_id");
            u.setAttributes(attrs);
            resource.update(u);
        }
        removeRealmRoles(userId, STAFF_ROLES);
        logoutAllSessions(userId);
        log.info("Revoked partner staff {} from partner {}", userId, partnerId);
    }

    // ────────────────────────── люди заведения (админка) ──────────────────────────

    /** Роли заведения: их снимает «убрать из заведения». CUSTOMER и админские не трогаем никогда. */
    static final List<String> VENUE_ROLES = List.of("PARTNER", "PARTNER_OWNER", "PARTNER_MANAGER", "PARTNER_STAFF");

    static final String ACCOUNT_EXISTS_MESSAGE = "Аккаунт с таким email/телефоном уже есть";

    /**
     * Аккаунт глазами админки заведения. Кто он заведению (владелец или сотрудник),
     * решает partner-service — здесь только факты из Keycloak. Время — epoch millis, 0 — неизвестно.
     */
    public record PartnerPersonView(String userId, String username, String firstName, String lastName,
                                    String email, String phone, boolean enabled, String partnerId,
                                    List<String> roles, long createdAtMillis, long lastLoginAtMillis) {}

    /** Роли нового человека по роли из админки: владелец — PARTNER + PARTNER_OWNER, менеджер получает и PARTNER_STAFF. */
    static List<String> venueRolesFor(String role) {
        String r = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        return switch (r) {
            case "OWNER", "PARTNER_OWNER" -> List.of("PARTNER", "PARTNER_OWNER");
            case "MANAGER", "PARTNER_MANAGER", "STAFF", "PARTNER_STAFF" -> staffRolesFor(r);
            default -> throw new FoodSaveException("BAD_ROLE", "Неизвестная роль: " + role);
        };
    }

    /** Служебный аккаунт поддержки заведения — не человек заведения: не показываем и не меняем. */
    static boolean isSupportAccount(UserRepresentation u) {
        return "true".equalsIgnoreCase(attribute(u, "support_account"))
                || (u.getUsername() != null && u.getUsername().startsWith("support-"));
    }

    /** Email из админки: пусто — нет email, иначе в нижнем регистре. */
    static String adminEmail(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Телефон из админки к виду, в котором он хранится и логином, и атрибутом phone:
     * казахстанский — +7XXXXXXXXXX, иностранный с «+» — плюс и цифры. Остальное — ошибка:
     * по кривому номеру человек потом не войдёт.
     */
    static String adminPhone(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String phone = normalizePhone(raw);
        if (phone.matches("\\+7\\d{10}")) return phone;
        String digits = raw.replaceAll("\\D", "");
        if (raw.trim().startsWith("+") && digits.length() >= 10 && digits.length() <= 15) return "+" + digits;
        throw new FoodSaveException("BAD_PHONE", "Неверный формат телефона — укажите номер вида +7 700 000 00 00");
    }

    /**
     * Текст ошибки политики паролей Keycloak по-русски. Keycloak отвечает
     * {@code {"error":"invalidPasswordMinLengthMessage", ...}} — узнаём правило по ключу.
     */
    static String passwordPolicyMessage(String keycloakBody) {
        String body = keycloakBody == null ? "" : keycloakBody;
        if (body.contains("invalidPasswordMinLength")) return "Пароль слишком короткий";
        if (body.contains("invalidPasswordMaxLength")) return "Пароль слишком длинный";
        if (body.contains("invalidPasswordMinDigits")) return "В пароле должны быть цифры";
        if (body.contains("invalidPasswordMinLowerCaseChars")) return "В пароле должны быть строчные буквы";
        if (body.contains("invalidPasswordMinUpperCaseChars")) return "В пароле должны быть заглавные буквы";
        if (body.contains("invalidPasswordMinSpecialChars")) return "В пароле должны быть спецсимволы";
        if (body.contains("invalidPasswordNotUsername")) return "Пароль не должен совпадать с логином";
        if (body.contains("invalidPasswordNotEmail")) return "Пароль не должен совпадать с email";
        if (body.contains("invalidPasswordHistory")) return "Этот пароль уже использовался — придумайте новый";
        if (body.contains("invalidPasswordBlacklisted")) return "Пароль слишком простой";
        return "Пароль не подходит: не короче 8 символов и не совпадает с логином";
    }

    /** Аккаунты заведения: все с partner_id этого заведения плюс {@code userIds} (владелец, строки partner_staff). */
    public List<PartnerPersonView> listPartnerPeople(String partnerId, java.util.Collection<String> userIds) {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        admin.realm(props.keycloak().realm()).users().searchByAttributes("partner_id:" + partnerId)
                .forEach(u -> ids.add(u.getId()));
        if (userIds != null) {
            userIds.stream().filter(id -> id != null && !id.isBlank()).forEach(ids::add);
        }
        List<PartnerPersonView> people = new java.util.ArrayList<>();
        for (String id : ids) partnerPerson(id).ifPresent(people::add);
        return people;
    }

    /** Один аккаунт; удалённый и служебный аккаунт поддержки — пусто. */
    public Optional<PartnerPersonView> partnerPerson(String userId) {
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u;
        try {
            u = resource.toRepresentation();
        } catch (jakarta.ws.rs.NotFoundException | jakarta.ws.rs.BadRequestException e) {
            return Optional.empty();
        }
        if (isSupportAccount(u)) return Optional.empty();
        List<String> roles = resource.roles().realmLevel().listEffective().stream()
                .map(RoleRepresentation::getName)
                .filter(APP_ROLES::contains)
                .sorted()
                .toList();
        long lastLogin = 0;
        try {
            // Только живые сессии: событий входа realm не хранит. Нет сессии — время неизвестно.
            lastLogin = resource.getUserSessions().stream()
                    .mapToLong(s -> s.getStart())
                    .max().orElse(0);
        } catch (RuntimeException e) {
            log.debug("Sessions of {} not read: {}", userId, e.getMessage());
        }
        return Optional.of(new PartnerPersonView(u.getId(), u.getUsername(), u.getFirstName(), u.getLastName(),
                u.getEmail(), attribute(u, "phone"), Boolean.TRUE.equals(u.isEnabled()),
                attribute(u, "partner_id"), roles,
                u.getCreatedTimestamp() == null ? 0 : u.getCreatedTimestamp(), lastLogin));
    }

    /**
     * Занят ли email (как email или логин) или телефон (как логин или атрибут phone)
     * другим аккаунтом — не {@code exceptUserId}.
     */
    boolean contactTaken(String email, String phone, String exceptUserId) {
        java.util.function.Predicate<UserRepresentation> other = u -> !u.getId().equals(exceptUserId);
        if (email != null
                && (findByEmail(email).filter(other).isPresent() || findByUsername(email).filter(other).isPresent())) {
            return true;
        }
        if (phone != null) {
            if (findByUsername(phone).filter(other).isPresent()) return true;
            return admin.realm(props.keycloak().realm()).users().searchByAttributes("phone:" + phone)
                    .stream().anyMatch(other);
        }
        return false;
    }

    /**
     * Админ заводит человека заведения сразу включённым, без письма. Логин — email,
     * а без email — телефон. Пароль уходит только в Keycloak и не логируется.
     *
     * @param role OWNER | MANAGER | STAFF
     */
    public String adminCreatePartnerPerson(String partnerId, String firstName, String lastName,
                                           String email, String phone, String password, String role) {
        List<String> roles = venueRolesFor(role);
        String login = adminEmail(email);
        String normalizedPhone = adminPhone(phone);
        if (login == null && normalizedPhone == null) {
            throw new FoodSaveException("CONTACT_REQUIRED", "Укажите email или телефон");
        }
        if (contactTaken(login, normalizedPhone, null)) {
            throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
        }
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        UserRepresentation user = new UserRepresentation();
        user.setUsername(login != null ? login : normalizedPhone);
        if (login != null) {
            user.setEmail(login);
            // Адрес вписал администратор FoodSave — как и у владельца из админки, считаем его подтверждённым.
            user.setEmailVerified(true);
        }
        user.setEnabled(true);
        user.setFirstName(personName(firstName, "Сотрудник"));
        user.setLastName(personName(lastName, "FoodSave"));
        Map<String, List<String>> attributes = new java.util.HashMap<>();
        attributes.put("locale", List.of("ru"));
        attributes.put("partner_id", List.of(partnerId));
        if (normalizedPhone != null) attributes.put("phone", List.of(normalizedPhone));
        user.setAttributes(attributes);
        String userId;
        try (Response response = users.create(user)) {
            if (response.getStatus() == 409) {
                throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
            }
            if (response.getStatus() != 201) {
                throw createFailed("partner person", response);
            }
            String location = response.getHeaderString("Location");
            userId = location.substring(location.lastIndexOf('/') + 1);
        }
        try {
            resetPasswordOrReject(userId, password);
            assignRoles(userId, roles);
            ensurePartnerAttribute(userId, partnerId);
            log.info("Admin created partner person {} with {} for partner {}", userId, roles, partnerId);
            return userId;
        } catch (RuntimeException e) {
            try {
                users.delete(userId);
            } catch (RuntimeException cleanupError) {
                log.warn("Could not remove partner person after a failed setup: {}", cleanupError.getMessage());
            }
            throw e;
        }
    }

    /**
     * Данные входа человека заведения. Пустое поле — не менять. Новый email
     * меняет и логин, если логином был старый email; новый телефон — если логином был старый телефон.
     */
    public void adminUpdatePartnerPerson(String userId, String firstName, String lastName,
                                         String email, String phone) {
        UserRepresentation u = existingUser(userId);
        guardManageable(u);
        String newEmail = adminEmail(email);
        String newPhone = adminPhone(phone);
        String oldEmail = u.getEmail();
        String oldPhone = attribute(u, "phone");
        boolean emailChanged = newEmail != null && !newEmail.equalsIgnoreCase(oldEmail);
        boolean phoneChanged = newPhone != null && !newPhone.equals(oldPhone);
        if (contactTaken(emailChanged ? newEmail : null, phoneChanged ? newPhone : null, userId)) {
            throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
        }
        if (firstName != null && !firstName.isBlank()) u.setFirstName(personName(firstName, u.getFirstName()));
        if (lastName != null && !lastName.isBlank()) u.setLastName(personName(lastName, u.getLastName()));
        if (emailChanged) {
            if (oldEmail != null && oldEmail.equalsIgnoreCase(u.getUsername())) u.setUsername(newEmail);
            u.setEmail(newEmail);
            u.setEmailVerified(true);
        }
        if (phoneChanged) {
            if (oldPhone != null && oldPhone.equals(u.getUsername())) u.setUsername(newPhone);
            Map<String, List<String>> attrs = u.getAttributes() == null
                    ? new java.util.HashMap<>() : new java.util.HashMap<>(u.getAttributes());
            attrs.put("phone", List.of(newPhone));
            u.setAttributes(attrs);
        }
        try {
            admin.realm(props.keycloak().realm()).users().get(userId).update(u);
        } catch (jakarta.ws.rs.ClientErrorException e) {
            if (e.getResponse() != null && e.getResponse().getStatus() == 409) {
                throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
            }
            log.warn("Keycloak rejected update of {}: HTTP {}", userId,
                    e.getResponse() == null ? "?" : e.getResponse().getStatus());
            throw new FoodSaveException("UPDATE_REJECTED", "Keycloak не принял изменения аккаунта");
        }
        log.info("Admin updated partner person {} (email changed: {}, phone changed: {})",
                userId, emailChanged, phoneChanged);
    }

    // ────────────────────────── администраторы FoodSave ──────────────────────────

    /**
     * Super Admin заводит администратора сам: имя, email, телефон и пароль. Аккаунт сразу
     * включён, email подтверждён, realm-роль ADMIN (права дальше даёт роль admin-platform).
     * Пароль уходит только в Keycloak и не логируется ни при каком исходе.
     */
    public String adminCreateAdminAccount(String firstName, String lastName, String email,
                                          String phone, String password) {
        String login = adminEmail(email);
        if (login == null) throw new FoodSaveException("CONTACT_REQUIRED", "Укажите email");
        String normalizedPhone = adminPhone(phone);
        if (password == null || password.length() < 10) {
            throw new FoodSaveException("PASSWORD_REJECTED", "Пароль — не короче 10 символов");
        }
        if (contactTaken(login, normalizedPhone, null)) {
            throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
        }
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        UserRepresentation user = new UserRepresentation();
        user.setUsername(login);
        user.setEmail(login);
        user.setEmailVerified(true);
        user.setEnabled(true);
        user.setFirstName(personName(firstName, "Администратор"));
        user.setLastName(personName(lastName, "FoodSave"));
        Map<String, List<String>> attributes = new java.util.HashMap<>();
        attributes.put("locale", List.of("ru"));
        if (normalizedPhone != null) attributes.put("phone", List.of(normalizedPhone));
        user.setAttributes(attributes);
        String userId;
        try (Response response = users.create(user)) {
            if (response.getStatus() == 409) {
                throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
            }
            if (response.getStatus() != 201) {
                throw createFailed("admin", response);
            }
            String location = response.getHeaderString("Location");
            userId = location.substring(location.lastIndexOf('/') + 1);
        }
        try {
            resetPasswordOrReject(userId, password);
            assignRoles(userId, List.of("ADMIN"));
            log.info("Admin account created {} ({})", userId, maskEmail(login));
            return userId;
        } catch (RuntimeException e) {
            try {
                users.delete(userId);
            } catch (RuntimeException cleanupError) {
                log.warn("Could not remove admin account after a failed setup: {}", cleanupError.getMessage());
            }
            throw e;
        }
    }

    /**
     * Включить/выключить вход администратора (мягкое удаление в admin-platform).
     * Только аккаунты с ролью ADMIN; Super Admin так не выключить.
     */
    public void adminSetAdminEnabled(String userId, boolean enabled) {
        UserRepresentation u = existingUser(userId);
        if (!hasRealmRole(userId, "ADMIN") || hasRealmRole(userId, "SUPER_ADMIN")) {
            throw new FoodSaveException("PROTECTED_ACCOUNT", "Этот аккаунт нельзя выключить из списка администраторов");
        }
        // Решение администратора сильнее удаления по желанию человека: снимаем метку
        // удаления, чтобы вход не «отменил удаление» и не включил выключенную учётку.
        boolean marked = u.getAttributes() != null && u.getAttributes().containsKey(DELETED_AT_ATTR);
        if (marked) {
            Map<String, List<String>> attrs = new java.util.HashMap<>(u.getAttributes());
            attrs.remove(DELETED_AT_ATTR);
            u.setAttributes(attrs);
        }
        if (marked || Boolean.TRUE.equals(u.isEnabled()) != enabled) {
            u.setEnabled(enabled);
            admin.realm(props.keycloak().realm()).users().get(userId).update(u);
        }
        if (!enabled) logoutAllSessions(userId);
        log.info("Admin account {} enabled={}", userId, enabled);
    }

    /** Новый постоянный пароль и выход из всех сессий. Сам пароль не логируется. */
    public void adminSetPassword(String userId, String password) {
        guardManageable(existingUser(userId));
        resetPasswordOrReject(userId, password);
        logoutAllSessions(userId);
        log.info("Admin set a new password for keycloak user {}", userId);
    }

    /** Включить или выключить вход; выключение ещё и завершает все сессии. */
    public void adminSetEnabled(String userId, boolean enabled) {
        UserRepresentation u = existingUser(userId);
        guardManageable(u);
        // Решение администратора сильнее удаления по желанию человека: снимаем метку
        // удаления, чтобы вход не «отменил удаление» и не включил выключенную учётку.
        boolean marked = u.getAttributes() != null && u.getAttributes().containsKey(DELETED_AT_ATTR);
        if (marked) {
            Map<String, List<String>> attrs = new java.util.HashMap<>(u.getAttributes());
            attrs.remove(DELETED_AT_ATTR);
            u.setAttributes(attrs);
        }
        if (marked || Boolean.TRUE.equals(u.isEnabled()) != enabled) {
            u.setEnabled(enabled);
            admin.realm(props.keycloak().realm()).users().get(userId).update(u);
        }
        if (!enabled) logoutAllSessions(userId);
        log.info("Admin set enabled={} for keycloak user {}", enabled, userId);
    }

    /**
     * Убрать человека из заведения: снять partner_id и роли заведения, завершить сессии.
     * Аккаунт остаётся — он может быть и покупателем. Удалённый аккаунт — не ошибка.
     */
    public void adminRemovePartnerPerson(String userId, String partnerId) {
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u;
        try {
            u = resource.toRepresentation();
        } catch (jakarta.ws.rs.NotFoundException e) {
            log.info("Remove partner person: keycloak user {} is gone", userId);
            return;
        }
        guardManageable(u);
        String current = attribute(u, "partner_id");
        if (current != null && !current.equals(partnerId)) {
            throw new ConflictException("OTHER_PARTNER", "Аккаунт привязан к другому заведению");
        }
        if (current != null) {
            Map<String, List<String>> attrs = new java.util.HashMap<>(u.getAttributes());
            attrs.remove("partner_id");
            u.setAttributes(attrs);
            resource.update(u);
        }
        removeRealmRoles(userId, VENUE_ROLES);
        logoutAllSessions(userId);
        log.info("Removed keycloak user {} from partner {}", userId, partnerId);
    }

    /**
     * Сменить роль человека в заведении (админка): роли заведения выставляются ровно
     * под {@code role}, лишние снимаются; partner_id — этого заведения. Сессии завершаются,
     * чтобы новый набор ролей попал в токен при следующем входе.
     *
     * @param role OWNER | MANAGER | STAFF
     */
    public void adminSetPartnerPersonRole(String userId, String partnerId, String role) {
        List<String> wanted = venueRolesFor(role);
        UserRepresentation u = existingUser(userId);
        guardManageable(u);
        String current = attribute(u, "partner_id");
        if (current != null && !current.equals(partnerId)) {
            throw new ConflictException("OTHER_PARTNER", "Аккаунт привязан к другому заведению");
        }
        ensurePartnerAttribute(userId, partnerId);
        assignRoles(userId, wanted);
        removeRealmRoles(userId, VENUE_ROLES.stream().filter(r -> !wanted.contains(r)).toList());
        logoutAllSessions(userId);
        log.info("Admin set venue roles {} for keycloak user {} in partner {}", wanted, userId, partnerId);
    }

    /**
     * Из карточки заведения меняются только люди заведений. Нельзя: служебный аккаунт поддержки,
     * администраторов и аккаунты без связи с заведением (покупатели) — gRPC открыт внутри сети,
     * и без этой проверки любой внутренний вызов мог бы сменить пароль любому клиенту.
     */
    private void guardManageable(UserRepresentation u) {
        java.util.Set<String> roles = admin.realm(props.keycloak().realm()).users().get(u.getId())
                .roles().realmLevel().listEffective().stream()
                .map(RoleRepresentation::getName).collect(java.util.stream.Collectors.toSet());
        boolean adminAccount = roles.contains("ADMIN") || roles.contains("SUPER_ADMIN");
        boolean venuePerson = attribute(u, "partner_id") != null
                || roles.stream().anyMatch(VENUE_ROLES::contains);
        if (isSupportAccount(u) || adminAccount || !venuePerson) {
            throw new ConflictException("PROTECTED_ACCOUNT", "Этот аккаунт нельзя менять из карточки заведения");
        }
    }

    /** Как {@link #setPassword}, но с причиной отказа политики паролей по-русски. */
    private void resetPasswordOrReject(String userId, String password) {
        CredentialRepresentation cred = new CredentialRepresentation();
        cred.setType(CredentialRepresentation.PASSWORD);
        cred.setTemporary(false);
        cred.setValue(password);
        try {
            admin.realm(props.keycloak().realm()).users().get(userId).resetPassword(cred);
        } catch (jakarta.ws.rs.BadRequestException e) {
            String body = null;
            try {
                body = e.getResponse().readEntity(String.class);
            } catch (RuntimeException ignored) {
                // Тело уже прочитано или его нет — останется общий текст.
            }
            throw new FoodSaveException("PASSWORD_REJECTED", passwordPolicyMessage(body), e);
        }
    }

    private UserRepresentation existingUser(String userId) {
        try {
            return admin.realm(props.keycloak().realm()).users().get(userId).toRepresentation();
        } catch (jakarta.ws.rs.NotFoundException e) {
            throw new FoodSaveException("USER_NOT_FOUND", "Аккаунт не найден");
        }
    }

    /** Снимает только те роли из списка, что у пользователя назначены напрямую. */
    private void removeRealmRoles(String userId, List<String> names) {
        if (names.isEmpty()) return;
        var roles = admin.realm(props.keycloak().realm()).users().get(userId).roles().realmLevel();
        List<RoleRepresentation> present = roles.listAll().stream()
                .filter(r -> names.contains(r.getName()))
                .toList();
        if (!present.isEmpty()) roles.remove(present);
    }

    /** Выключенный аккаунт владельца, чья заявка заведения ещё на проверке. */
    public boolean isPendingPartnerOwner(String username) {
        try {
            return findByUsername(username.trim().toLowerCase(Locale.ROOT))
                    .map(brief -> fullUser(brief.getId()))
                    .map(this::looksPendingOwner)
                    .orElse(false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Выключен, к заведению не привязан и помечен заявкой. Если User Profile
     * realm выбросил необъявленный атрибут — узнаём по роли PARTNER: обычная
     * неподтверждённая регистрация покупателя её не получает.
     */
    private boolean looksPendingOwner(UserRepresentation u) {
        if (Boolean.TRUE.equals(u.isEnabled()) || attribute(u, "partner_id") != null) return false;
        return attribute(u, PENDING_APPLICATION_ATTR) != null || hasRealmRole(u.getId(), "PARTNER");
    }

    /**
     * Keycloak с включённым User Profile молча выбрасывает необъявленные
     * атрибуты. Перечитываем пользователя и, если partner_id не сохранился,
     * дописываем его отдельным update; не вышло — честная ошибка, а не
     * владелец, который войти войдёт, но ничего не увидит.
     */
    private void ensurePartnerAttribute(String userId, String partnerId) {
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u = resource.toRepresentation();
        if (partnerId.equals(attribute(u, "partner_id"))) return;
        Map<String, List<String>> attrs = u.getAttributes() == null
                ? new java.util.HashMap<>() : new java.util.HashMap<>(u.getAttributes());
        attrs.put("partner_id", List.of(partnerId));
        u.setAttributes(attrs);
        resource.update(u);
        if (!partnerId.equals(attribute(resource.toRepresentation(), "partner_id"))) {
            throw new FoodSaveException("KEYCLOAK_ATTRIBUTE_REJECTED",
                    "Keycloak не сохранил partner_id: разрешите атрибут в User Profile realm");
        }
    }

    private boolean hasRealmRole(String userId, String role) {
        return admin.realm(props.keycloak().realm()).users().get(userId)
                .roles().realmLevel().listEffective().stream()
                .anyMatch(r -> role.equals(r.getName()));
    }

    private static String attribute(UserRepresentation u, String name) {
        if (u.getAttributes() == null) return null;
        List<String> values = u.getAttributes().get(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    /**
     * Выдаёт роли, которые есть в realm. Роль, которой в этом realm нет
     * (на dev не заведена PARTNER_OWNER), пропускаем с предупреждением:
     * раньше из-за неё падало всё создание владельца, а права владельца
     * и так даёт PARTNER. Если не нашлось ни одной роли — это ошибка.
     */
    private void assignRoles(String userId, List<String> roleNames) {
        var realm = admin.realm(props.keycloak().realm());
        List<RoleRepresentation> roles = new java.util.ArrayList<>();
        for (String name : roleNames) {
            try {
                roles.add(realm.roles().get(name).toRepresentation());
            } catch (jakarta.ws.rs.NotFoundException e) {
                log.warn("Realm role {} is missing, skipped", name);
            }
        }
        if (roles.isEmpty()) {
            throw new FoodSaveException("KEYCLOAK_ROLE_MISSING", "В Keycloak нет ролей " + roleNames);
        }
        realm.users().get(userId).roles().realmLevel().add(roles);
    }

    /** Роли FoodSave: всё остальное, что раздаёт Keycloak сам, роли приложения не заменяет. */
    private static final java.util.Set<String> APP_ROLES = java.util.Set.of(
            "CUSTOMER", "PARTNER", "PARTNER_OWNER", "PARTNER_MANAGER", "PARTNER_STAFF",
            "ADMIN", "SUPER_ADMIN");

    /**
     * Чинит аккаунт без единой роли приложения.
     *
     * <p>Такой пользователь заходит успешно, но упирается в «недостаточно прав»
     * на каждом экране: и заказы, и баллы, и поддержка закрыты
     * {@code hasRole('CUSTOMER')}. Сам он из этого состояния не выберется —
     * выдаём роль покупателя при входе.</p>
     *
     * <p>Партнёрам и админам ничего не добавляем: у них роль есть, условие
     * не срабатывает.</p>
     */
    void healMissingRole(String userId) {
        try {
            var realm = admin.realm(props.keycloak().realm());
            boolean hasAppRole = realm.users().get(userId).roles().realmLevel().listEffective()
                    .stream().anyMatch(role -> APP_ROLES.contains(role.getName()));
            if (hasAppRole) return;
            ensureCustomerRole(userId);
            log.warn("User {} had no application role; granted CUSTOMER", userId);
        } catch (RuntimeException e) {
            // Вход важнее починки роли: не даём этому уронить логин.
            log.warn("Cannot check roles for {}: {}", userId, e.getMessage());
        }
    }

    /** Issue tokens via the password grant. Caller must have already verified OTP. */
    public OtpDtos.TokenResponse issueTokensForPhone(String phone, String email) {
        return issueTokensForUserId(ensureUserByPhone(phone, email));
    }

    /** Метка служебного пароля: его можно менять, это не пароль человека. */
    private static final String SYSTEM_CREDENTIAL_LABEL = "foodsave-system";

    /**
     * Токены для уже проверенного пользователя (вход по коду, Google, Apple).
     *
     * <p>Основной путь — token exchange: клиент foodsave-web меняет свой токен
     * на токен пользователя, пароль не трогается. Раньше здесь всегда ставился
     * случайный пароль, и человек, заведший пароль при регистрации, после входа
     * через Google или по коду больше не мог войти по своему паролю.</p>
     *
     * <p>Если обмен недоступен, служебный пароль ставим только тому, у кого
     * своего пароля нет, — иначе отказываем, но пароль человека не трогаем.</p>
     */
    public OtpDtos.TokenResponse issueTokensForUserId(String userId) {
        reviveOrReject(userId);
        healMissingRole(userId);
        try {
            return exchangeForUser(userId);
        } catch (RuntimeException e) {
            log.warn("token exchange for {} failed: {}", userId, e.getMessage());
        }
        var userResource = admin.realm(props.keycloak().realm()).users().get(userId);
        boolean hasOwnPassword = userResource.credentials().stream()
                .anyMatch(c -> CredentialRepresentation.PASSWORD.equals(c.getType())
                        && !SYSTEM_CREDENTIAL_LABEL.equals(c.getUserLabel()));
        if (hasOwnPassword) {
            throw new FoodSaveException("TOKEN_ISSUE_FAILED",
                    "Не удалось войти, попробуйте ещё раз или войдите по паролю");
        }
        UserRepresentation user = userResource.toRepresentation();
        String oneTimePassword = "Otp-aA1!" + UUID.randomUUID() + "-" + Math.abs(RNG.nextLong());
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setTemporary(false);
        credential.setValue(oneTimePassword);
        credential.setUserLabel(SYSTEM_CREDENTIAL_LABEL);
        userResource.resetPassword(credential);
        return tokenRequest(passwordGrantForm(user.getUsername(), oneTimePassword));
    }

    /** Direct naked impersonation: токен выдаётся от имени пользователя без его пароля. */
    private OtpDtos.TokenResponse exchangeForUser(String userId) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange");
        form.add("client_id", props.keycloak().webClientId());
        form.add("client_secret", props.keycloak().webClientSecret());
        form.add("scope", OFFLINE_SCOPE);
        form.add("requested_subject", userId);
        form.add("requested_token_type", "urn:ietf:params:oauth:token-type:refresh_token");
        return tokenRequest(form);
    }

    /** Логин служебного аккаунта поддержки заведения: по нему его и находим. */
    public static String supportUsername(String partnerId) {
        return "support-" + partnerId;
    }

    /**
     * Служебный аккаунт поддержки FoodSave для заведения — под ним админ работает в кабинете
     * партнёра («Войти как партнёр»). Отдельный от владельца: у большинства заведений владельца
     * в новой системе ещё нет, а действия поддержки не должны выглядеть как действия владельца.
     * Без пароля — войти в него можно только через админку. Повтор безопасен.
     */
    public String ensureSupportAccount(String partnerId, String partnerName) {
        String username = supportUsername(partnerId);
        Optional<UserRepresentation> found = findByUsername(username);
        if (found.isPresent()) {
            String id = found.get().getId();
            ensurePartnerAttribute(id, partnerId);
            if (!Boolean.TRUE.equals(found.get().isEnabled())) {
                UserResource r = admin.realm(props.keycloak().realm()).users().get(id);
                UserRepresentation u = r.toRepresentation();
                u.setEnabled(true);
                r.update(u);
            }
            return id;
        }
        UsersResource users = admin.realm(props.keycloak().realm()).users();
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail("support+" + partnerId + "@foodsave.kz");
        user.setEmailVerified(true);
        user.setEnabled(true);
        user.setFirstName("Поддержка FoodSave");
        user.setLastName(supportLastName(partnerName));
        Map<String, List<String>> attributes = new java.util.HashMap<>();
        attributes.put("partner_id", List.of(partnerId));
        attributes.put("support_account", List.of("true"));
        attributes.put("locale", List.of("ru"));
        user.setAttributes(attributes);
        String userId;
        try (Response response = users.create(user)) {
            if (response.getStatus() == 409) {
                // Создали параллельным запросом — берём существующий.
                return findByUsername(username).map(UserRepresentation::getId)
                        .orElseThrow(() -> new FoodSaveException("KEYCLOAK_USER_CREATE_FAILED", "Support account conflict"));
            }
            if (response.getStatus() != 201) {
                throw createFailed("support account", response);
            }
            String location = response.getHeaderString("Location");
            userId = location.substring(location.lastIndexOf('/') + 1);
        }
        assignRoles(userId, List.of("PARTNER", "PARTNER_OWNER"));
        log.info("Created support account for partner {}", partnerId);
        return userId;
    }

    /**
     * Фамилия служебного аккаунта — название заведения. Keycloak (person-name-prohibited-characters)
     * не принимает в имени {@code <>&"$%!#?§;*~/\\|^=[]{}()}, а в названиях бывает «Кафе | Адрес 19/1» —
     * такие символы заменяем пробелом.
     */
    /**
     * Имя или фамилия для Keycloak. Realm проверяет их правилом person-name-prohibited-characters
     * и на {@code <>&"$%!#?§;*~/\|^=[]{}()} отвечает 400 — а админ легко вписывает туда название
     * заведения вроде «KULINAR&CA | ТРЦ». Такие символы заменяем пробелом, а не отказываем.
     */
    static String personName(String raw, String fallback) {
        String name = raw == null ? "" : raw
                .replaceAll("[<>&\"$%!#?§;*~/\\\\|^=\\[\\]{}()\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) return fallback;
        return name.length() > 200 ? name.substring(0, 200).trim() : name;
    }

    /**
     * Keycloak отказался создать аккаунт. Причину (errorMessage из его ответа) пишем в лог и
     * отдаём наружу: «HTTP 400» без неё не говорит, что именно исправить в форме.
     */
    private static FoodSaveException createFailed(String what, Response response) {
        String body = "";
        try {
            if (response.hasEntity()) body = response.readEntity(String.class);
        } catch (RuntimeException ignored) {
            // тело уже прочитано или недоступно — остаётся только код
        }
        String reason = "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"(?:errorMessage|error_description|error)\"\\s*:\\s*\"([^\"]{1,200})\"").matcher(body == null ? "" : body);
        if (m.find()) reason = m.group(1);
        log.warn("Keycloak refused to create {}: HTTP {} {}", what, response.getStatus(),
                reason.isEmpty() ? "(no reason in response)" : reason);
        return new FoodSaveException("KEYCLOAK_USER_CREATE_FAILED",
                "Cannot create " + what + " in Keycloak: HTTP " + response.getStatus()
                        + (reason.isEmpty() ? "" : " — " + reason));
    }

    static String supportLastName(String partnerName) {
        String name = partnerName == null ? "" : partnerName
                .replaceAll("[<>&\"$%!#?§;*~/\\\\|^=\\[\\]{}()\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) return "Заведение";
        return name.length() > 200 ? name.substring(0, 200).trim() : name;
    }

    /**
     * Полная сессия от имени аккаунта (token exchange): access + refresh, как у обычного входа.
     * Refresh остаётся у админа — сессия продлевается сама, пока он работает.
     */
    public OtpDtos.TokenResponse issueImpersonationSession(String userId) {
        try {
            // Тот же обмен, что при входе по коду: сессия как у обычного входа партнёра.
            return exchangeForUser(userId);
        } catch (FoodSaveException e) {
            log.warn("impersonation token exchange for {} failed: {}", userId, e.getMessage());
            throw new FoodSaveException("IMPERSONATION_UNAVAILABLE",
                    "Keycloak не выдал токен для входа в кабинет (token exchange недоступен)");
        }
    }

    private OtpDtos.TokenResponse tokenRequest(MultiValueMap<String, String> form) {
        Map<?, ?> resp;
        try {
            resp = webClient.post()
                    .uri("/realms/{realm}/protocol/openid-connect/token", props.keycloak().realm())
                    .contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block();
        } catch (org.springframework.web.reactive.function.client.WebClientResponseException e) {
            throw new FoodSaveException("TOKEN_ISSUE_FAILED", "Keycloak error: " + e.getStatusCode()
                    + " " + e.getResponseBodyAsString());
        }
        if (resp == null || resp.get("access_token") == null) {
            throw new FoodSaveException("TOKEN_ISSUE_FAILED", "No tokens from Keycloak");
        }
        return new OtpDtos.TokenResponse(
                (String) resp.get("access_token"),
                (String) resp.get("refresh_token"),
                (String) resp.get("token_type"),
                ((Number) resp.get("expires_in")).longValue()
        );
    }

    /**
     * Имя из Apple (приходит только при первом входе) — ставим, если в аккаунте
     * стоит заглушка «FoodSave User». Настоящее имя не перезаписываем.
     */
    public void fillNameIfPlaceholder(String userId, String firstName, String lastName) {
        if ((firstName == null || firstName.isBlank()) && (lastName == null || lastName.isBlank())) return;
        var userResource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u = userResource.toRepresentation();
        boolean placeholder = "FoodSave".equals(u.getFirstName()) && "User".equals(u.getLastName());
        if (!placeholder) return;
        if (firstName != null && !firstName.isBlank()) u.setFirstName(personName(firstName, u.getFirstName()));
        // Заглушку «User» не оставляем: без фамилии она пустая, как и раньше.
        u.setLastName(personName(lastName, ""));
        userResource.update(u);
    }

    public UserRepresentation userById(String userId) {
        return admin.realm(props.keycloak().realm()).users().get(userId).toRepresentation();
    }

    /** Логин по email/username + паролю (password grant). Неверные креды → INVALID_CREDENTIALS. */
    public OtpDtos.TokenResponse loginWithPassword(String username, String password) {
        // Чиним роль до выдачи токена: в уже выданный она не попадёт,
        // и человек снова упрётся в «недостаточно прав» до перелогина.
        findByUsername(username).ifPresent(user -> healMissingRole(user.getId()));

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("username", username);
        form.add("password", password);
        form.add("client_id", props.keycloak().webClientId());
        form.add("client_secret", props.keycloak().webClientSecret());
        form.add("scope", OFFLINE_SCOPE);

        Map<?, ?> resp;
        try {
            resp = webClient.post()
                    .uri("/realms/{realm}/protocol/openid-connect/token", props.keycloak().realm())
                    .contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block();
        } catch (org.springframework.web.reactive.function.client.WebClientResponseException e) {
            if (e.getStatusCode().value() == 401 || e.getStatusCode().value() == 400) {
                // Владелец подал заявку и пробует войти до решения — объясняем, а не
                // «неверный пароль». Что такой email занят, и так видно по регистрации.
                if (isPendingPartnerOwner(username)) {
                    throw new FoodSaveException("PARTNER_APPLICATION_PENDING",
                            "Заявка на проверке. Мы сообщим, когда заведение подключат.");
                }
                throw new FoodSaveException("INVALID_CREDENTIALS", "Неверный email или пароль");
            }
            throw new FoodSaveException("TOKEN_ISSUE_FAILED", "Keycloak error: " + e.getStatusCode());
        }
        if (resp == null) throw new FoodSaveException("TOKEN_ISSUE_FAILED", "No response from Keycloak");
        return new OtpDtos.TokenResponse(
                (String) resp.get("access_token"),
                (String) resp.get("refresh_token"),
                (String) resp.get("token_type"),
                ((Number) resp.get("expires_in")).longValue()
        );
    }

    public OtpDtos.TokenResponse refresh(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);
        form.add("client_id", props.keycloak().webClientId());
        form.add("client_secret", props.keycloak().webClientSecret());

        Map<?, ?> resp;
        try {
            resp = webClient.post()
                    .uri("/realms/{realm}/protocol/openid-connect/token", props.keycloak().realm())
                    .contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block();
        } catch (org.springframework.web.reactive.function.client.WebClientResponseException e) {
            throw new FoodSaveException("REFRESH_FAILED", "Refresh token is invalid or expired");
        }
        if (resp == null) throw new FoodSaveException("REFRESH_FAILED", "Cannot refresh token");
        return new OtpDtos.TokenResponse(
                (String) resp.get("access_token"),
                (String) resp.get("refresh_token"),
                (String) resp.get("token_type"),
                ((Number) resp.get("expires_in")).longValue()
        );
    }

    public void logout(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("refresh_token", refreshToken);
        form.add("client_id", props.keycloak().webClientId());
        form.add("client_secret", props.keycloak().webClientSecret());

        try {
            webClient.post()
                    .uri("/realms/{realm}/protocol/openid-connect/logout", props.keycloak().realm())
                    .contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve()
                    .toBodilessEntity()
                    .block();
        } catch (org.springframework.web.reactive.function.client.WebClientResponseException e) {
            throw new FoodSaveException("LOGOUT_FAILED", "Refresh token is invalid or expired");
        }
    }

    /** Отозвать все активные сессии пользователя (Keycloak admin user-logout). */
    public record AppleToken(String clientId, String refreshToken) {}

    /** Refresh token Apple храним в атрибутах пользователя: доступ к ним только у админа. */
    public void storeAppleToken(String userId, String clientId, String refreshToken) {
        var resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u = resource.toRepresentation();
        Map<String, List<String>> attrs = u.getAttributes() == null
                ? new java.util.HashMap<>() : new java.util.HashMap<>(u.getAttributes());
        attrs.put("apple_client_id", List.of(clientId));
        attrs.put("apple_refresh_token", List.of(refreshToken));
        u.setAttributes(attrs);
        resource.update(u);
    }

    public Optional<AppleToken> appleToken(String userId) {
        UserRepresentation u = admin.realm(props.keycloak().realm()).users().get(userId).toRepresentation();
        if (u.getAttributes() == null) return Optional.empty();
        List<String> client = u.getAttributes().get("apple_client_id");
        List<String> token = u.getAttributes().get("apple_refresh_token");
        if (client == null || client.isEmpty() || token == null || token.isEmpty()) return Optional.empty();
        return Optional.of(new AppleToken(client.getFirst(), token.getFirst()));
    }

    /** Когда человек сам удалил аккаунт. По этой метке отличаем удаление от блокировки. */
    public static final String DELETED_AT_ATTR = "account_deleted_at";

    /** Сколько после удаления аккаунт можно вернуть обычным входом. */
    static final java.time.Duration DELETE_GRACE = java.time.Duration.ofDays(30);

    /** Удаление аккаунта: блокируем вход, завершаем сессии, стираем токен Apple. */
    public void disableAndLogout(String userId) {
        var resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u = resource.toRepresentation();
        // Учётку уже выключили (блокировка, неподтверждённая регистрация): метку удаления
        // не ставим — иначе вход «отменил бы удаление» и включил заблокированного.
        boolean wasEnabled = Boolean.TRUE.equals(u.isEnabled());
        u.setEnabled(false);
        Map<String, List<String>> attrs = u.getAttributes() == null
                ? new java.util.HashMap<>() : new java.util.HashMap<>(u.getAttributes());
        attrs.remove("apple_refresh_token");
        if (wasEnabled) attrs.put(DELETED_AT_ATTR, List.of(java.time.Instant.now().toString()));
        u.setAttributes(attrs);
        resource.update(u);
        resource.logout();
    }

    /**
     * Вход через Google/Apple в учётку, которую начали регистрировать по email и не
     * подтвердили кодом (она выключена). Провайдер подтвердил, что почта принадлежит
     * вошедшему, — учётку включаем. Пароль, заданный при неподтверждённой регистрации,
     * удаляем: его мог задать посторонний, заняв чужой адрес заранее.
     */
    public void activatePendingRegistration(String userId) {
        var resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u = resource.toRepresentation();
        if (Boolean.TRUE.equals(u.isEnabled()) || Boolean.TRUE.equals(u.isEmailVerified())) return;
        Map<String, List<String>> attrs = u.getAttributes() == null ? Map.of() : u.getAttributes();
        // Только незавершённая регистрация покупателя: не удалённый, не сотрудник, не заявка заведения.
        if (attrs.containsKey(DELETED_AT_ATTR) || attrs.containsKey(PENDING_APPLICATION_ATTR)
                || attrs.containsKey("partner_id") || attrs.containsKey("support_account")) return;
        boolean customerOnly = resource.roles().realmLevel().listAll().stream()
                .map(RoleRepresentation::getName)
                .allMatch(name -> name.equals("CUSTOMER") || name.startsWith("default-roles")
                        || name.equals("offline_access") || name.equals("uma_authorization"));
        if (!customerOnly) return;
        for (var credential : resource.credentials()) {
            if ("password".equals(credential.getType())) resource.removeCredential(credential.getId());
        }
        u.setEnabled(true);
        u.setEmailVerified(true);
        resource.update(u);
        log.info("Pending registration {} activated by social sign-in", userId);
    }

    /**
     * Перед выдачей токенов уже проверенному человеку (код, Google, Apple).
     *
     * <p>Token exchange выдаёт токены и выключенной учётке, но первое же обновление
     * Keycloak отклоняет («User disabled») — человека выбрасывало из приложения через
     * 15 минут после входа. Поэтому выключенной учётке токены не выдаём вовсе.</p>
     *
     * <p>Исключение — аккаунт, который человек удалил сам меньше 30 дней назад: вход
     * отменяет удаление. Заблокированным и неподтверждённым учёткам вход закрыт.</p>
     */
    public void reviveOrReject(String userId) {
        var resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation u = resource.toRepresentation();
        if (Boolean.TRUE.equals(u.isEnabled())) return;
        List<String> mark = u.getAttributes() == null ? null : u.getAttributes().get(DELETED_AT_ATTR);
        java.time.Instant deletedAt = null;
        try {
            if (mark != null && !mark.isEmpty()) deletedAt = java.time.Instant.parse(mark.getFirst());
        } catch (java.time.format.DateTimeParseException ignored) {
            // Нечитаемая метка — считаем, что это не удаление по желанию человека.
        }
        if (deletedAt == null || deletedAt.plus(DELETE_GRACE).isBefore(java.time.Instant.now())) {
            throw new FoodSaveException("ACCOUNT_DISABLED",
                    "Аккаунт отключён. Напишите в поддержку, чтобы восстановить доступ");
        }
        // Сначала профиль: если user-service не подтвердил, учётку не включаем — иначе
        // человек вошёл бы в аккаунт с профилем, всё ещё помеченным удалённым.
        if (profiles == null || !profiles.restoreDeleted(userId, u.getEmail())) {
            throw new FoodSaveException("ACCOUNT_RESTORE_FAILED",
                    "Не удалось восстановить аккаунт, попробуйте ещё раз");
        }
        Map<String, List<String>> attrs = new java.util.HashMap<>(u.getAttributes());
        attrs.remove(DELETED_AT_ATTR);
        u.setAttributes(attrs);
        u.setEnabled(true);
        resource.update(u);
        log.info("Account {} restored by sign-in within the deletion grace period", userId);
    }

    public void logoutAllSessions(String userId) {
        admin.realm(props.keycloak().realm()).users().get(userId).logout();
        log.info("Logged out all sessions for keycloak user {}", userId);
    }

    /**
     * Смена пароля. Валидируем `currentPassword` через password-grant; в случае
     * успеха ставим новый пароль через Admin reset-password. Для OTP-пользователей
     * (без password credential) password-grant вернёт 401 — это {@code NO_PASSWORD_FLOW}.
     */
    public void changePassword(String userId, String username, String currentPassword, String newPassword) {
        // 1. Validate current via direct-grant
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("client_id", props.keycloak().webClientId());
        form.add("client_secret", props.keycloak().webClientSecret());
        form.add("username", username);
        form.add("password", currentPassword);
        try {
            webClient.post()
                    .uri("/realms/{realm}/protocol/openid-connect/token", props.keycloak().realm())
                    .contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve().toBodilessEntity().block();
        } catch (Exception e) {
            throw new FoodSaveException("INVALID_CREDENTIALS", "Current password is incorrect");
        }
        // 2. Reset via admin
        CredentialRepresentation cred = new CredentialRepresentation();
        cred.setType(CredentialRepresentation.PASSWORD);
        cred.setTemporary(false);
        cred.setValue(newPassword);
        admin.realm(props.keycloak().realm()).users().get(userId).resetPassword(cred);
        // 3. silent logout of all sessions — клиент перелогинится свежим refresh
        admin.realm(props.keycloak().realm()).users().get(userId).logout();
        log.info("Password changed for keycloak user {}", userId);
    }

    // ────────────────────────── регистрация по email + паролю ──────────────────────────

    /** Аккаунт по email — нужен и регистрации, и сбросу пароля. */
    public Optional<UserRepresentation> findByEmail(String email) {
        List<UserRepresentation> found = admin.realm(props.keycloak().realm()).users()
                .searchByEmail(email.trim().toLowerCase(Locale.ROOT), true);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    public Optional<UserRepresentation> findByUsername(String username) {
        List<UserRepresentation> found = admin.realm(props.keycloak().realm()).users()
                .searchByUsername(username, true);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    /**
     * Заводит аккаунт выключенным: до подтверждения кода войти по нему нельзя.
     * Пароль ставится сразу, поэтому нигде не приходится хранить его в открытом виде.
     */
    public String createPendingUser(String email, String password, String firstName,
                                    String lastName, String phone, String locale) {
        UsersResource users = admin.realm(props.keycloak().realm()).users();

        UserRepresentation u = new UserRepresentation();
        u.setUsername(email.trim().toLowerCase(Locale.ROOT));
        u.setEmail(email.trim().toLowerCase(Locale.ROOT));
        u.setEmailVerified(false);
        u.setEnabled(false);
        u.setFirstName(personName(firstName, "FoodSave"));
        u.setLastName(personName(lastName, "-"));
        Map<String, List<String>> attrs = new java.util.HashMap<>();
        attrs.put("locale", List.of(locale == null || locale.isBlank() ? "ru" : locale));
        if (phone != null && !phone.isBlank()) {
            attrs.put("phone", List.of(normalizePhone(phone)));
            attrs.put("phone_verified", List.of("false"));
        }
        u.setAttributes(attrs);

        String userId;
        try (Response r = users.create(u)) {
            if (r.getStatus() == 409) {
                throw new ConflictException("Пользователь с таким email уже зарегистрирован");
            }
            if (r.getStatus() != 201) {
                throw createFailed("user", r);
            }
            String location = r.getHeaderString("Location");
            userId = location.substring(location.lastIndexOf('/') + 1);
        }
        try {
            setPassword(userId, password);
            ensureCustomerRole(userId);
        } catch (RuntimeException e) {
            try {
                users.delete(userId);
            } catch (RuntimeException cleanupError) {
                log.warn("Could not remove rejected pending user {}: {}", userId, cleanupError.getMessage());
            }
            throw passwordRejected(e);
        }
        log.info("Pending registration created for {} → {}", maskEmail(email), userId);
        return userId;
    }

    public void setPassword(String userId, String password) {
        CredentialRepresentation cred = new CredentialRepresentation();
        cred.setType(CredentialRepresentation.PASSWORD);
        cred.setTemporary(false);
        cred.setValue(password);
        try {
            admin.realm(props.keycloak().realm()).users().get(userId).resetPassword(cred);
        } catch (jakarta.ws.rs.BadRequestException e) {
            throw passwordRejected(e);
        }
    }

    /** Подтверждение кода: включаем аккаунт и помечаем email проверенным. */
    public void activateUser(String userId) {
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation user = resource.toRepresentation();
        user.setEnabled(true);
        user.setEmailVerified(true);
        resource.update(user);
    }

    /** Обновление профиля при повторной попытке регистрации на тот же неподтверждённый email. */
    public void updatePendingProfile(String userId, String password, String firstName,
                                     String lastName, String phone, String locale) {
        UserResource resource = admin.realm(props.keycloak().realm()).users().get(userId);
        UserRepresentation user = resource.toRepresentation();
        user.setFirstName(personName(firstName, "FoodSave"));
        user.setLastName(personName(lastName, "-"));
        Map<String, List<String>> attrs = user.getAttributes() == null
                ? new java.util.HashMap<>() : new java.util.HashMap<>(user.getAttributes());
        attrs.put("locale", List.of(locale == null || locale.isBlank() ? "ru" : locale));
        if (phone != null && !phone.isBlank()) {
            attrs.put("phone", List.of(normalizePhone(phone)));
            attrs.put("phone_verified", List.of("false"));
        }
        user.setAttributes(attrs);
        resource.update(user);
        setPassword(userId, password);
    }

    /**
     * Вход разрешён и по email, и по телефону, поэтому логин сначала превращается
     * в keycloak username: у OTP-аккаунтов это телефон, у зарегистрированных — email.
     */
    public String resolveUsername(String login) {
        String trimmed = login.trim();
        Optional<UserRepresentation> byUsername = findByUsername(trimmed.toLowerCase(Locale.ROOT));
        if (byUsername.isPresent()) return byUsername.get().getUsername();

        if (trimmed.contains("@")) {
            return findByEmail(trimmed).map(UserRepresentation::getUsername).orElse(trimmed);
        }
        // Телефон в любом виде (8 700…, +7 (700) …) сводим к +77001234567: так он хранится
        // и логином (вход по SMS), и атрибутом phone (аккаунт по email).
        String phone = normalizePhone(trimmed);
        if (!phone.equals(trimmed)) {
            Optional<UserRepresentation> byPhoneLogin = findByUsername(phone);
            if (byPhoneLogin.isPresent()) return byPhoneLogin.get().getUsername();
        }
        // Атрибут phone не подтверждён: его может вписать себе кто угодно. Берём аккаунт, только
        // если номер ровно у одного — иначе чужой «двойник» перехватывал бы вход по телефону.
        List<UserRepresentation> byPhone = admin.realm(props.keycloak().realm()).users()
                .searchByAttributes("phone:" + phone);
        return byPhone.size() == 1 ? byPhone.get(0).getUsername() : trimmed;
    }

    /**
     * Казахстанский номер к виду +7XXXXXXXXXX: 8XXXXXXXXXX и XXXXXXXXXX (10 цифр) → +7…,
     * пробелы, скобки и дефисы убираются. Не похоже на номер — возвращаем как есть.
     */
    static String normalizePhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 11 && (digits.startsWith("8") || digits.startsWith("7"))) return "+7" + digits.substring(1);
        if (digits.length() == 10) return "+7" + digits;
        return raw.trim();
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" : email.charAt(0) + "***" + email.substring(at);
    }

    private static FoodSaveException passwordRejected(RuntimeException cause) {
        return new FoodSaveException("PASSWORD_REJECTED",
                "Пароль должен содержать не менее 8 символов и не совпадать с логином", cause);
    }

    /** Поиск возвращает brief-представление без атрибутов, поэтому телефон читаем отдельным запросом. */
    public UserRepresentation fullUser(String userId) {
        return admin.realm(props.keycloak().realm()).users().get(userId).toRepresentation();
    }

    /** Получить username из Keycloak по user id (для смены пароля). */
    public String getUsername(String userId) {
        return admin.realm(props.keycloak().realm()).users().get(userId).toRepresentation().getUsername();
    }

    private MultiValueMap<String, String> passwordGrantForm(String username, String password) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("client_id", props.keycloak().webClientId());
        form.add("client_secret", props.keycloak().webClientSecret());
        form.add("username", username);
        form.add("password", password);
        return form;
    }

    /**
     * Данные входа покупателя из админки. Пустое поле — не менять. Логин покупателя —
     * телефон (+7XXXXXXXXXX), у входа через Google/Apple — email: новый телефон/email
     * становится и логином, если логином был старый (по OTP человек входит по логину,
     * иначе он завёл бы второй аккаунт). Админов и служебные аккаунты не трогаем.
     *
     * @param previousPhone телефон из профиля user-service — у старых аккаунтов атрибута phone нет
     */
    public void adminUpdateCustomerAccount(String userId, String firstName, String lastName,
                                           String email, String phone, String previousPhone) {
        UserRepresentation u = existingUser(userId);
        java.util.Set<String> roles = admin.realm(props.keycloak().realm()).users().get(u.getId())
                .roles().realmLevel().listEffective().stream()
                .map(RoleRepresentation::getName).collect(java.util.stream.Collectors.toSet());
        // Только чистый покупатель: любой служебный, заведенческий или админский аккаунт — мимо.
        // Список разрешённых ролей, а не запрещённых: новая служебная роль не откроет правку сама.
        java.util.Set<String> customerRoles = java.util.Set.of("CUSTOMER", "offline_access", "uma_authorization",
                "default-roles-" + props.keycloak().realm());
        String partnerAttr = attribute(u, "partner_id");
        boolean venuePerson = partnerAttr != null && !partnerAttr.isBlank();
        if (isSupportAccount(u) || venuePerson || !customerRoles.containsAll(roles)) {
            throw new ConflictException("PROTECTED_ACCOUNT", "Этот аккаунт нельзя менять из карточки покупателя");
        }
        String newEmail = adminEmail(email);
        String newPhone = adminPhone(phone);
        String oldEmail = u.getEmail();
        String oldPhone = attribute(u, "phone");
        String prevPhone = previousPhone == null || previousPhone.isBlank() ? null : normalizePhone(previousPhone);
        String username = u.getUsername();
        boolean emailChanged = newEmail != null && !newEmail.equalsIgnoreCase(oldEmail);
        boolean phoneChanged = newPhone != null && !newPhone.equals(oldPhone) && !newPhone.equals(username);
        if (contactTaken(emailChanged ? newEmail : null, phoneChanged ? newPhone : null, userId)) {
            throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
        }
        String expectedUsername = username;
        if (firstName != null && !firstName.isBlank()) u.setFirstName(personName(firstName, u.getFirstName()));
        if (lastName != null && !lastName.isBlank()) u.setLastName(personName(lastName, u.getLastName()));
        if (emailChanged) {
            if (oldEmail != null && oldEmail.equalsIgnoreCase(username)) expectedUsername = newEmail;
            u.setEmail(newEmail);
            u.setEmailVerified(true);
        }
        if (phoneChanged) {
            boolean phoneLogin = username != null && (username.equals(oldPhone) || username.equals(prevPhone)
                    || username.matches("\\+7\\d{10}"));
            if (phoneLogin) expectedUsername = newPhone;
            Map<String, List<String>> attrs = u.getAttributes() == null
                    ? new java.util.HashMap<>() : new java.util.HashMap<>(u.getAttributes());
            attrs.put("phone", List.of(newPhone));
            u.setAttributes(attrs);
        }
        if (expectedUsername != null && !expectedUsername.equals(username)) u.setUsername(expectedUsername);
        try {
            admin.realm(props.keycloak().realm()).users().get(userId).update(u);
        } catch (jakarta.ws.rs.ClientErrorException e) {
            if (e.getResponse() != null && e.getResponse().getStatus() == 409) {
                throw new ConflictException("ACCOUNT_EXISTS", ACCOUNT_EXISTS_MESSAGE);
            }
            log.warn("Keycloak rejected customer update of {}: HTTP {}", userId,
                    e.getResponse() == null ? "?" : e.getResponse().getStatus());
            throw new FoodSaveException("UPDATE_REJECTED", "Keycloak не принял изменения аккаунта");
        }
        if (expectedUsername != null && !expectedUsername.equals(username)) {
            String actual = existingUser(userId).getUsername();
            if (!expectedUsername.equalsIgnoreCase(actual)) {
                log.warn("Keycloak kept the old login of customer {} (editUsernameAllowed?)", userId);
                throw new FoodSaveException("UPDATE_REJECTED",
                        "Keycloak не дал сменить логин — телефон/email для входа остались прежними");
            }
        }
        log.info("Admin updated customer account {} (email changed: {}, phone changed: {})",
                userId, emailChanged, phoneChanged);
    }
}
