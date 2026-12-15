package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerRepository;
import kz.foodsave.partnerservice.domain.PartnerStaff;
import kz.foodsave.partnerservice.domain.PartnerStaffRepository;
import kz.foodsave.partnerservice.grpc.AuthOwnerClient;
import kz.foodsave.proto.auth.PartnerPerson;
import kz.foodsave.proto.auth.PartnerPersonResult;
import kz.foodsave.proto.auth.StaffAccessResult;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Люди заведения в админке: владельцы и сотрудники.
 *
 * <p>Аккаунты живут в Keycloak (auth-service по gRPC), а здесь решается, кто
 * заведению кто. Владелец — {@code partners.keycloak_user_id} или аккаунт с
 * {@code partner_id} этого заведения и ролью PARTNER / PARTNER_OWNER. Сотрудник —
 * строка {@code partner_staff} (и активная, и отключённая) или аккаунт с
 * {@code partner_id} и ролью сотрудника без строки (привязан до таблицы).
 * Служебный аккаунт поддержки {@code support-<partnerId>} — не человек заведения.</p>
 *
 * <p>Каждое изменение сначала проводится в Keycloak, потом в базе, и пишется
 * в журнал заведения от имени администратора. Пароль нигде не логируется.</p>
 */
@Service
@Transactional
public class PartnerPeopleService {

    private static final Logger log = LoggerFactory.getLogger(PartnerPeopleService.class);

    public static final String OWNER = "OWNER";
    public static final String STAFF = "STAFF";

    /** Ответы auth-service, которые означают «так нельзя» (409), а не сбой. */
    private static final Set<String> CONFLICT_CODES = Set.of(
            "ACCOUNT_EXISTS", "PROTECTED_ACCOUNT", "OTHER_PARTNER", "STAFF_OTHER_PARTNER", "STAFF_IS_OWNER");

    /** Ответы auth-service про неверные данные (400) — текст показываем как есть. */
    private static final Set<String> BAD_REQUEST_CODES = Set.of(
            "PASSWORD_REJECTED", "CONTACT_REQUIRED", "BAD_PHONE", "BAD_ROLE", "UPDATE_REJECTED");

    private final PartnerRepository partners;
    private final PartnerStaffRepository staff;
    private final AuthOwnerClient auth;
    private final PartnerService journal;

    public PartnerPeopleService(PartnerRepository partners, PartnerStaffRepository staff,
                                AuthOwnerClient auth, PartnerService journal) {
        this.partners = partners;
        this.staff = staff;
        this.auth = auth;
        this.journal = journal;
    }

    /**
     * Человек заведения для админки. {@code staffId} — строка partner_staff (у владельца null),
     * {@code active} — доступ в заведении, {@code enabled} — вход в Keycloak вообще.
     */
    public record Person(UUID keycloakUserId, UUID staffId, String kind, String role,
                         String firstName, String lastName, String email, String phone, String login,
                         boolean active, boolean enabled, Instant lastLoginAt, Instant invitedAt) {}

    /** 404 своим кодом и по-русски: общий NotFoundException отдаёт английский текст. */
    public static class PersonNotFoundException extends FoodSaveException {
        public PersonNotFoundException(String code, String message) {
            super(code, message);
        }
    }

    // ────────────────────────── список ──────────────────────────

    @Transactional(readOnly = true)
    public List<Person> list(UUID partnerId) {
        return team(partner(partnerId)).people();
    }

    // ────────────────────────── создание ──────────────────────────

    /**
     * Аккаунт сразу, без письма-приглашения. Владельца, если у заведения его ещё нет,
     * записываем в partners.keycloak_user_id; сотруднику — строка partner_staff.
     */
    public Person create(UUID partnerId, String firstName, String lastName, String email, String phone,
                         String password, String rawRole) {
        Partner p = partner(partnerId);
        PartnerStaff.Role role = parseRole(rawRole);
        if (isBlank(email) && isBlank(phone)) {
            throw new FoodSaveException("CONTACT_REQUIRED", "Укажите email или телефон");
        }
        PartnerPersonResult created = auth.adminCreatePerson(partnerId.toString(), firstName, lastName,
                trimOrNull(email), trimOrNull(phone), password, role.name());
        if (!created.getOk()) {
            if ("ACCOUNT_EXISTS".equals(created.getCode()) && role != PartnerStaff.Role.PARTNER_OWNER) {
                Person back = reAddFormerStaff(partnerId, firstName, lastName, email, password, role);
                if (back != null) return back;
            }
            log.warn("Admin create of a person for partner {} refused: {}", partnerId, created.getCode());
            throw failure(created.getCode(), created.getMessage(), "ACCOUNT_CREATE_FAILED", "Не удалось создать аккаунт");
        }
        PartnerPerson account = created.getPerson();
        UUID userId = UUID.fromString(account.getUserId());
        Person person;
        if (role == PartnerStaff.Role.PARTNER_OWNER) {
            if (p.getKeycloakUserId() == null) {
                p.setKeycloakUserId(userId);
                partners.save(p);
            }
            person = ownerPerson(p, account);
        } else {
            UUID admin = currentAdmin();
            PartnerStaff row = staff.findByPartnerIdAndKeycloakUserId(partnerId, userId)
                    .map(existing -> {
                        existing.reactivate(role, admin);
                        return existing;
                    })
                    .orElseGet(() -> new PartnerStaff(partnerId, userId, role, admin));
            staff.save(row);
            person = staffPerson(row, account);
        }
        journal.recordEvent("PARTNER_PERSON_CREATE", partnerId, null, auditView(person));
        log.info("Admin created {} {} for partner {}", person.role(), userId, partnerId);
        return person;
    }

    /** Роли, которые есть у любого аккаунта и ничего не значат. */
    private static boolean isDefaultRole(String role) {
        return role.startsWith("default-roles") || Set.of("offline_access", "uma_authorization",
                "manage-account", "manage-account-links", "view-profile").contains(role);
    }

    /**
     * Сотрудника отключили, а потом добавляют заново с той же почтой. Аккаунт после
     * отключения остаётся, поэтому создать его второй раз нельзя — возвращаем доступ
     * старому и ставим пароль из формы.
     *
     * <p>Пароль чужому аккаунту здесь задаёт владелец заведения, поэтому условия жёсткие:
     * человек уже был сотрудником ЭТОГО заведения и сейчас отключён; у аккаунта нет
     * никаких ролей, кроме служебных (то есть это не покупатель, не владелец, не
     * администратор); привязку к другому заведению и аккаунт владельца отсекает
     * grantStaff. Иначе — прежний отказ, и человека зовут приглашением по почте.</p>
     *
     * @return человек с возвращённым доступом или {@code null}, если это не тот случай
     */
    private Person reAddFormerStaff(UUID partnerId, String firstName, String lastName, String email,
                                    String password, PartnerStaff.Role role) {
        if (isBlank(email)) return null;
        var found = auth.findAccountByEmail(email.trim());
        if (!found.getExists() || isBlank(found.getUserId())) return null;
        UUID userId = UUID.fromString(found.getUserId());
        PartnerStaff row = staff.findByPartnerIdAndKeycloakUserId(partnerId, userId).orElse(null);
        if (row == null || row.isActive()) return null;

        PartnerPerson account = accountOf(partnerId, userId);
        if (account == null || !account.getEnabled()) return null;
        if (!account.getRolesList().stream().allMatch(PartnerPeopleService::isDefaultRole)) {
            throw new ConflictException("ACCOUNT_EXISTS",
                    "У этого человека уже есть свой аккаунт FoodSave — пригласите его по почте");
        }

        grantOrThrow(userId, partnerId, role);
        PartnerPersonResult changed = auth.adminSetPassword(userId.toString(), password);
        if (!changed.getOk()) {
            // Доступ уже выдан, а пароль неизвестен — забираем доступ обратно.
            auth.revokeStaff(userId.toString(), partnerId.toString());
            log.warn("Password for returning staff {} refused: {}", userId, changed.getCode());
            throw failure(changed.getCode(), changed.getMessage(), "PASSWORD_CHANGE_FAILED", "Не удалось задать пароль");
        }
        if (!isBlank(firstName) || !isBlank(lastName)) {
            PartnerPersonResult renamed = auth.adminUpdatePerson(userId.toString(),
                    trimOrNull(firstName), trimOrNull(lastName), null, null);
            if (!renamed.getOk()) log.warn("Rename of returning staff {} refused: {}", userId, renamed.getCode());
        }
        row.reactivate(role, currentAdmin());
        staff.save(row);
        PartnerPerson fresh = accountOf(partnerId, userId);
        Person person = staffPerson(row, fresh == null ? account : fresh);
        journal.recordEvent("PARTNER_PERSON_CREATE", partnerId, null, auditView(person));
        log.info("Returned {} {} to partner {}", person.role(), userId, partnerId);
        return person;
    }

    private PartnerPerson accountOf(UUID partnerId, UUID userId) {
        String id = userId.toString();
        return auth.listPartnerPeople(partnerId.toString(), List.of(id)).getPeopleList().stream()
                .filter(person -> id.equals(person.getUserId())).findFirst().orElse(null);
    }

    // ────────────────────────── изменение ──────────────────────────

    /**
     * Имя, email, телефон и роль. Пустое поле — не менять. Роль меняется в любую
     * сторону (владелец, менеджер, сотрудник), кроме последнего владельца.
     */
    public Person update(UUID partnerId, UUID keycloakUserId, String firstName, String lastName,
                         String email, String phone, String rawRole) {
        Partner p = partner(partnerId);
        Team team = team(p);
        Person target = team.find(keycloakUserId);

        PartnerStaff.Role newRole = isBlank(rawRole) ? null : parseRole(rawRole);
        if (newRole != null && OWNER.equals(target.kind()) && newRole != PartnerStaff.Role.PARTNER_OWNER
                && team.owners().stream().noneMatch(o -> !o.keycloakUserId().equals(keycloakUserId)
                        && team.hasAccount(o.keycloakUserId()))) {
            throw lastOwner();
        }

        boolean profileChange = !isBlank(firstName) || !isBlank(lastName) || !isBlank(email) || !isBlank(phone);
        if (profileChange) {
            PartnerPersonResult updated = auth.adminUpdatePerson(keycloakUserId.toString(),
                    trimOrNull(firstName), trimOrNull(lastName), trimOrNull(email), trimOrNull(phone));
            if (!updated.getOk()) {
                log.warn("Admin update of {} refused: {}", keycloakUserId, updated.getCode());
                throw failure(updated.getCode(), updated.getMessage(), "ACCOUNT_UPDATE_FAILED",
                        "Не удалось изменить аккаунт");
            }
        }

        if (newRole != null && !newRole.name().equals(target.role())) {
            if (OWNER.equals(target.kind())) {
                demoteOwner(p, team, target, newRole);
            } else if (newRole == PartnerStaff.Role.PARTNER_OWNER) {
                promoteToOwner(p, team, keycloakUserId);
            } else {
                PartnerStaff row = team.row(keycloakUserId);
                // Отключённому сотруднику роль выдадим при включении; сейчас — только запись.
                if (row == null || row.isActive()) grantOrThrow(keycloakUserId, partnerId, newRole);
                if (row != null) {
                    row.changeRole(newRole);
                    staff.save(row);
                }
            }
        }

        Person after = Optional.ofNullable(team(p).findOrNull(keycloakUserId)).orElse(target);
        journal.recordChange("PARTNER_PERSON_UPDATE", partnerId, auditView(target), auditView(after));
        return after;
    }

    /**
     * Сотрудник становится владельцем: роли владельца в Keycloak, строка partner_staff
     * больше не нужна (владельца узнают по ролям). Заведение без живого главного
     * владельца получает его.
     */
    private void promoteToOwner(Partner p, Team team, UUID keycloakUserId) {
        setRoleOrThrow(keycloakUserId, p.getId(), PartnerStaff.Role.PARTNER_OWNER);
        PartnerStaff row = team.row(keycloakUserId);
        if (row != null) staff.delete(row);
        if (p.getKeycloakUserId() == null || !team.hasAccount(p.getKeycloakUserId())) {
            p.setKeycloakUserId(keycloakUserId);
            partners.save(p);
        }
    }

    /**
     * Владелец становится менеджером или сотрудником. Последнего владельца — нельзя
     * (проверено до вызова). Если это был главный владелец, главным становится другой.
     */
    private void demoteOwner(Partner p, Team team, Person target, PartnerStaff.Role newRole) {
        UUID id = target.keycloakUserId();
        setRoleOrThrow(id, p.getId(), newRole);
        if (id.equals(p.getKeycloakUserId())) {
            p.setKeycloakUserId(team.owners().stream().map(Person::keycloakUserId)
                    .filter(o -> !o.equals(id) && team.hasAccount(o)).findFirst().orElse(null));
            partners.save(p);
        }
        UUID admin = currentAdmin();
        PartnerStaff row = team.row(id);
        if (row == null) {
            row = new PartnerStaff(p.getId(), id, newRole, admin);
        } else {
            row.reactivate(newRole, admin);
        }
        if (!target.enabled()) row.deactivate();
        staff.save(row);
    }

    private void setRoleOrThrow(UUID keycloakUserId, UUID partnerId, PartnerStaff.Role role) {
        PartnerPersonResult result = auth.adminSetPersonRole(keycloakUserId.toString(), partnerId.toString(), role.name());
        if (result.getOk()) return;
        log.warn("Role change of {} to {} refused: {}", keycloakUserId, role, result.getCode());
        throw failure(result.getCode(), result.getMessage(), "ROLE_CHANGE_FAILED", "Не удалось сменить роль");
    }

    /** Новый постоянный пароль; все сессии человека завершаются. */
    public void setPassword(UUID partnerId, UUID keycloakUserId, String password) {
        Person target = team(partner(partnerId)).find(keycloakUserId);
        PartnerPersonResult result = auth.adminSetPassword(keycloakUserId.toString(), password);
        if (!result.getOk()) {
            log.warn("Admin password reset of {} refused: {}", keycloakUserId, result.getCode());
            throw failure(result.getCode(), result.getMessage(), "PASSWORD_CHANGE_FAILED", "Не удалось сменить пароль");
        }
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("keycloakUserId", keycloakUserId.toString());
        after.put("login", target.login());
        after.put("passwordChanged", true);
        journal.recordEvent("PARTNER_PERSON_PASSWORD", partnerId, null, after);
    }

    // ────────────────────────── вход вкл/выкл ──────────────────────────

    /** Выключить вход и завершить сессии; строка сотрудника — неактивна. Последнего владельца — нельзя. */
    public void deactivate(UUID partnerId, UUID keycloakUserId) {
        Team team = team(partner(partnerId));
        Person target = team.find(keycloakUserId);
        if (OWNER.equals(target.kind()) && target.enabled()
                && team.owners().stream().noneMatch(o -> o.enabled() && !o.keycloakUserId().equals(keycloakUserId))) {
            throw lastOwner();
        }
        PartnerPersonResult result = auth.adminSetEnabled(keycloakUserId.toString(), false);
        if (!result.getOk()) {
            log.warn("Admin disable of {} refused: {}", keycloakUserId, result.getCode());
            throw failure(result.getCode(), result.getMessage(), "ACCOUNT_DISABLE_FAILED", "Не удалось отключить вход");
        }
        PartnerStaff row = team.row(keycloakUserId);
        if (row != null && row.isActive()) {
            row.deactivate();
            staff.save(row);
        }
        journal.recordEvent("PARTNER_PERSON_DEACTIVATE", partnerId, stateView(target), Map.of(
                "keycloakUserId", keycloakUserId.toString(), "enabled", false, "active", false));
    }

    /** Включить вход; сотруднику заново выдаём partner_id и роли — их могли снять. */
    public void activate(UUID partnerId, UUID keycloakUserId) {
        Team team = team(partner(partnerId));
        Person target = team.find(keycloakUserId);
        PartnerStaff row = team.row(keycloakUserId);
        if (STAFF.equals(target.kind()) && row != null) {
            grantOrThrow(keycloakUserId, partnerId, row.getRole());
        }
        PartnerPersonResult result = auth.adminSetEnabled(keycloakUserId.toString(), true);
        if (!result.getOk()) {
            log.warn("Admin enable of {} refused: {}", keycloakUserId, result.getCode());
            throw failure(result.getCode(), result.getMessage(), "ACCOUNT_ENABLE_FAILED", "Не удалось включить вход");
        }
        if (row != null && !row.isActive()) {
            row.reactivate(row.getRole(), row.getInvitedBy());
            staff.save(row);
        }
        journal.recordEvent("PARTNER_PERSON_ACTIVATE", partnerId, stateView(target), Map.of(
                "keycloakUserId", keycloakUserId.toString(), "enabled", true, "active", true));
    }

    // ────────────────────────── убрать из заведения ──────────────────────────

    /**
     * Убрать из заведения. Аккаунт Keycloak остаётся — человек может быть и покупателем:
     * снимаются только partner_id и роли заведения. Единственного владельца — нельзя.
     */
    public void remove(UUID partnerId, UUID keycloakUserId) {
        Partner p = partner(partnerId);
        Team team = team(p);
        Person target = team.find(keycloakUserId);
        if (OWNER.equals(target.kind())) {
            // Владелец без аккаунта (удалён в Keycloak) — только мусорная ссылка, её убрать можно.
            boolean real = team.hasAccount(keycloakUserId);
            if (real && team.owners().stream().noneMatch(o -> !o.keycloakUserId().equals(keycloakUserId)
                    && team.hasAccount(o.keycloakUserId()))) {
                throw lastOwner();
            }
            PartnerPersonResult result = auth.adminRemovePerson(keycloakUserId.toString(), partnerId.toString());
            if (!result.getOk()) {
                log.warn("Admin removal of owner {} refused: {}", keycloakUserId, result.getCode());
                throw failure(result.getCode(), result.getMessage(), "PERSON_REMOVE_FAILED",
                        "Не удалось убрать человека из заведения");
            }
            if (keycloakUserId.equals(p.getKeycloakUserId())) {
                p.setKeycloakUserId(null);
                partners.save(p);
            }
        } else {
            StaffAccessResult revoked = auth.revokeStaff(keycloakUserId.toString(), partnerId.toString());
            if (!revoked.getOk()) {
                log.warn("Admin removal of staff {} refused: {}", keycloakUserId, revoked.getCode());
                throw failure(revoked.getCode(), revoked.getMessage(), "STAFF_REVOKE_FAILED",
                        "Не удалось отключить доступ сотрудника");
            }
        }
        PartnerStaff row = team.row(keycloakUserId);
        if (row != null) staff.delete(row);
        journal.recordEvent("PARTNER_PERSON_REMOVE", partnerId, auditView(target), null);
        log.info("Admin removed {} {} from partner {}", target.kind(), keycloakUserId, partnerId);
    }

    // ────────────────────────── состав заведения ──────────────────────────

    /** Снимок команды: люди по порядку (владельцы, потом сотрудники) и строки partner_staff. */
    record Team(List<Person> people, Map<UUID, PartnerStaff> rows, Set<UUID> accounts) {

        Person find(UUID keycloakUserId) {
            Person found = findOrNull(keycloakUserId);
            if (found == null) {
                throw new PersonNotFoundException("PERSON_NOT_FOUND", "Человек не найден в этом заведении");
            }
            return found;
        }

        Person findOrNull(UUID keycloakUserId) {
            return people.stream().filter(x -> x.keycloakUserId().equals(keycloakUserId)).findFirst().orElse(null);
        }

        PartnerStaff row(UUID keycloakUserId) {
            return rows.get(keycloakUserId);
        }

        List<Person> owners() {
            return people.stream().filter(x -> OWNER.equals(x.kind())).toList();
        }

        boolean hasAccount(UUID keycloakUserId) {
            return accounts.contains(keycloakUserId);
        }
    }

    Team team(Partner p) {
        List<PartnerStaff> rows = new ArrayList<>(staff.findByPartnerId(p.getId()));
        rows.sort(Comparator.comparing(PartnerStaff::getInvitedAt, Comparator.nullsLast(Comparator.naturalOrder())));
        Set<String> ids = new LinkedHashSet<>();
        if (p.getKeycloakUserId() != null) ids.add(p.getKeycloakUserId().toString());
        rows.forEach(r -> ids.add(r.getKeycloakUserId().toString()));

        Map<String, PartnerPerson> accounts = new LinkedHashMap<>();
        auth.listPartnerPeople(p.getId().toString(), ids).getPeopleList().stream()
                .filter(a -> !isSupportAccount(a))
                .forEach(a -> accounts.put(a.getUserId(), a));

        Map<UUID, PartnerStaff> rowByUser = new LinkedHashMap<>();
        rows.forEach(r -> rowByUser.put(r.getKeycloakUserId(), r));

        List<Person> owners = new ArrayList<>();
        List<Person> members = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String primary = p.getKeycloakUserId() == null ? null : p.getKeycloakUserId().toString();

        // Главный владелец — первым, даже если его аккаунта в Keycloak уже нет: иначе админ
        // не увидел бы, что у заведения висит мёртвая ссылка на владельца.
        if (primary != null) {
            PartnerPerson a = accounts.get(primary);
            owners.add(a != null ? ownerPerson(p, a) : ghostOwner(p));
            seen.add(primary);
        }
        for (PartnerPerson a : accounts.values()) {
            if (seen.contains(a.getUserId())) continue;
            PartnerStaff row = rowByUser.get(UUID.fromString(a.getUserId()));
            boolean legacyOwnerRow = row != null && row.getRole() == PartnerStaff.Role.PARTNER_OWNER;
            if (isOwnerAccount(p, a) || legacyOwnerRow) {
                owners.add(ownerPerson(p, a));
                seen.add(a.getUserId());
            }
        }
        for (PartnerStaff r : rows) {
            String id = r.getKeycloakUserId().toString();
            if (seen.contains(id)) continue;
            members.add(staffPerson(r, accounts.get(id)));
            seen.add(id);
        }
        // Сотрудники, привязанные в Keycloak без строки partner_staff.
        for (PartnerPerson a : accounts.values()) {
            if (seen.contains(a.getUserId())) continue;
            String role = staffRoleOf(a);
            if (role != null && p.getId().toString().equals(a.getPartnerId())) {
                members.add(new Person(UUID.fromString(a.getUserId()), null, STAFF, role,
                        emptyToNull(a.getFirstName()), emptyToNull(a.getLastName()), emptyToNull(a.getEmail()),
                        emptyToNull(a.getPhone()), emptyToNull(a.getUsername()), a.getEnabled(), a.getEnabled(),
                        millis(a.getLastLoginAtMillis()), millis(a.getCreatedAtMillis())));
                seen.add(a.getUserId());
            }
        }
        List<Person> people = new ArrayList<>(owners);
        people.addAll(members);
        Set<UUID> withAccount = new HashSet<>();
        accounts.keySet().forEach(id -> withAccount.add(UUID.fromString(id)));
        return new Team(List.copyOf(people), rowByUser, withAccount);
    }

    /** Владелец по Keycloak: partner_id этого заведения и роль PARTNER или PARTNER_OWNER. */
    static boolean isOwnerAccount(Partner p, PartnerPerson a) {
        if (p.getKeycloakUserId() != null && p.getKeycloakUserId().toString().equals(a.getUserId())) return true;
        return p.getId().toString().equals(a.getPartnerId())
                && (a.getRolesList().contains("PARTNER") || a.getRolesList().contains("PARTNER_OWNER"));
    }

    /** auth-service их уже не отдаёт — проверка на случай старого auth-service. */
    static boolean isSupportAccount(PartnerPerson a) {
        return a.getUsername().startsWith("support-");
    }

    private static String staffRoleOf(PartnerPerson a) {
        if (a.getRolesList().contains("PARTNER_MANAGER")) return PartnerStaff.Role.PARTNER_MANAGER.name();
        if (a.getRolesList().contains("PARTNER_STAFF")) return PartnerStaff.Role.PARTNER_STAFF.name();
        return null;
    }

    private static Person ownerPerson(Partner p, PartnerPerson a) {
        Instant invited = millis(a.getCreatedAtMillis());
        if (invited == null && a.getUserId().equals(String.valueOf(p.getKeycloakUserId()))) invited = p.getCreatedAt();
        return new Person(UUID.fromString(a.getUserId()), null, OWNER, PartnerStaff.Role.PARTNER_OWNER.name(),
                emptyToNull(a.getFirstName()), emptyToNull(a.getLastName()), emptyToNull(a.getEmail()),
                emptyToNull(a.getPhone()), emptyToNull(a.getUsername()), a.getEnabled(), a.getEnabled(),
                millis(a.getLastLoginAtMillis()), invited);
    }

    private static Person ghostOwner(Partner p) {
        return new Person(p.getKeycloakUserId(), null, OWNER, PartnerStaff.Role.PARTNER_OWNER.name(),
                null, null, p.getOwnerEmail(), null, null, false, false, null, p.getCreatedAt());
    }

    /** {@code a} — null, если аккаунта в Keycloak уже нет. */
    private static Person staffPerson(PartnerStaff r, PartnerPerson a) {
        return new Person(r.getKeycloakUserId(), r.getId(), STAFF, r.getRole().name(),
                a == null ? null : emptyToNull(a.getFirstName()),
                a == null ? null : emptyToNull(a.getLastName()),
                a == null ? null : emptyToNull(a.getEmail()),
                a == null ? null : emptyToNull(a.getPhone()),
                a == null ? null : emptyToNull(a.getUsername()),
                r.isActive(), a != null && a.getEnabled(),
                a == null ? null : millis(a.getLastLoginAtMillis()), r.getInvitedAt());
    }

    // ────────────────────────── внутреннее ──────────────────────────

    private Partner partner(UUID partnerId) {
        return partners.findById(partnerId)
                .orElseThrow(() -> new PersonNotFoundException("PARTNER_NOT_FOUND", "Заведение не найдено"));
    }

    private void grantOrThrow(UUID keycloakUserId, UUID partnerId, PartnerStaff.Role role) {
        StaffAccessResult granted = auth.grantStaff(keycloakUserId.toString(), partnerId.toString(), role.name());
        if (granted.getOk()) return;
        log.warn("Grant of {} to {} failed: {}", role, keycloakUserId, granted.getCode());
        throw failure(granted.getCode(), granted.getMessage(), "STAFF_GRANT_FAILED", "Не удалось выдать доступ сотруднику");
    }

    static FoodSaveException failure(String code, String message, String fallbackCode, String fallbackMessage) {
        String text = isBlank(message) ? fallbackMessage : message;
        if (CONFLICT_CODES.contains(code)) return new ConflictException(code, text);
        if ("USER_NOT_FOUND".equals(code)) return new PersonNotFoundException("PERSON_NOT_FOUND", "Аккаунт не найден");
        if (BAD_REQUEST_CODES.contains(code)) return new FoodSaveException(code, text);
        return new FoodSaveException(fallbackCode, text);
    }

    private static ConflictException lastOwner() {
        return new ConflictException("LAST_OWNER", "Это единственный владелец заведения — сначала добавьте другого");
    }

    /** Публичные имена ролей короткие; в базе и Keycloak — с префиксом PARTNER_. */
    static PartnerStaff.Role parseRole(String raw) {
        if (isBlank(raw)) throw new FoodSaveException("BAD_ROLE", "Укажите роль");
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "OWNER", "PARTNER_OWNER" -> PartnerStaff.Role.PARTNER_OWNER;
            case "MANAGER", "PARTNER_MANAGER" -> PartnerStaff.Role.PARTNER_MANAGER;
            case "STAFF", "PARTNER_STAFF" -> PartnerStaff.Role.PARTNER_STAFF;
            default -> throw new FoodSaveException("BAD_ROLE", "Неизвестная роль: " + raw);
        };
    }

    /** Что попадает в журнал о человеке. Пароля здесь нет и быть не может. */
    private static Map<String, Object> auditView(Person x) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("keycloakUserId", x.keycloakUserId() == null ? null : x.keycloakUserId().toString());
        m.put("kind", x.kind());
        m.put("role", x.role());
        m.put("firstName", x.firstName());
        m.put("lastName", x.lastName());
        m.put("email", x.email());
        m.put("phone", x.phone());
        m.put("login", x.login());
        return m;
    }

    private static Map<String, Object> stateView(Person x) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("keycloakUserId", x.keycloakUserId().toString());
        m.put("enabled", x.enabled());
        m.put("active", x.active());
        return m;
    }

    private static UUID currentAdmin() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
    }

    private static Instant millis(long epochMillis) {
        return epochMillis <= 0 ? null : Instant.ofEpochMilli(epochMillis);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimOrNull(String s) {
        return isBlank(s) ? null : s.trim();
    }

    private static String emptyToNull(String s) {
        return isBlank(s) ? null : s;
    }
}
