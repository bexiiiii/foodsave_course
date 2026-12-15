package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerInvitation;
import kz.foodsave.partnerservice.domain.PartnerInvitationRepository;
import kz.foodsave.partnerservice.domain.PartnerRepository;
import kz.foodsave.partnerservice.domain.PartnerStaff;
import kz.foodsave.partnerservice.domain.PartnerStaffRepository;
import kz.foodsave.partnerservice.grpc.AuthOwnerClient;
import kz.foodsave.proto.auth.CreatePartnerStaffResponse;
import kz.foodsave.proto.auth.FindAccountByEmailResponse;
import kz.foodsave.proto.auth.SendStaffInvitationResponse;
import kz.foodsave.proto.auth.StaffAccessResult;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Сотрудники заведения и приглашения в команду.
 *
 * <p>Доступ сотрудника живёт в Keycloak: атрибут {@code partner_id} (попадает в JWT)
 * и роли PARTNER_STAFF / PARTNER_MANAGER. Поэтому каждое изменение здесь —
 * принятие приглашения, смена роли, отключение — сначала проводится в
 * auth-service, и только потом в базе: иначе человек остался бы с доступом,
 * которого по нашей таблице у него уже нет.</p>
 */
@Service
@Transactional
public class StaffService {

    private static final Logger log = LoggerFactory.getLogger(StaffService.class);

    /** Ответы auth-service, которые означают «так нельзя», а не сбой. */
    private static final Set<String> GRANT_CONFLICTS = Set.of("STAFF_OTHER_PARTNER", "STAFF_IS_OWNER");

    private final PartnerRepository partners;
    private final PartnerStaffRepository staff;
    private final PartnerInvitationRepository invitations;
    private final AuthOwnerClient auth;
    private final String partnerWebUrl;

    public StaffService(PartnerRepository partners,
                        PartnerStaffRepository staff,
                        PartnerInvitationRepository invitations,
                        AuthOwnerClient auth,
                        @Value("${foodsave.partner-web-url:https://partner.foodsave.kz}") String partnerWebUrl) {
        this.partners = partners;
        this.staff = staff;
        this.invitations = invitations;
        this.auth = auth;
        this.partnerWebUrl = partnerWebUrl.endsWith("/")
                ? partnerWebUrl.substring(0, partnerWebUrl.length() - 1) : partnerWebUrl;
    }

    /** Что видит человек, открывший ссылку из письма, — до входа. */
    public record InvitationView(String partnerName, String email, PartnerStaff.Role role,
                                 PartnerInvitation.Status status, Instant expiresAt, boolean accountExists) {}

    /** Приглашение не принадлежит этому человеку: он вошёл не под тем email. */
    public static class InvitationEmailMismatchException extends FoodSaveException {
        public InvitationEmailMismatchException() {
            super("INVITATION_EMAIL_MISMATCH", "Приглашение отправлено на другой email");
        }
    }

    // ────────────────────────── приглашения (владелец) ──────────────────────────

    /**
     * Создать приглашение и отправить письмо. Письмо не ушло — приглашение
     * не сохраняется (транзакция откатывается), владелец видит ошибку и
     * просто приглашает ещё раз.
     */
    public PartnerInvitation invite(UUID partnerId, String email, PartnerStaff.Role role, UUID createdBy) {
        Partner p = partners.findById(partnerId)
                .orElseThrow(() -> new NotFoundException("Partner", partnerId.toString()));
        // Защита: сам owner может звать staff/manager, но не другого owner
        if (role == PartnerStaff.Role.PARTNER_OWNER) {
            throw new FoodSaveException("BAD_REQUEST", "Cannot invite as OWNER");
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (p.getOwnerEmail() != null && p.getOwnerEmail().trim().equalsIgnoreCase(normalized)) {
            throw new FoodSaveException("BAD_REQUEST", "Это email владельца заведения");
        }
        // Дубликат активного приглашения по email — отбить
        invitations.findByPartnerIdAndStatus(partnerId, PartnerInvitation.Status.PENDING.name())
                .stream()
                .filter(i -> i.getEmail().equalsIgnoreCase(normalized) && i.isUsable())
                .findAny()
                .ifPresent(i -> { throw new ConflictException("Active invitation already exists for this email"); });

        PartnerInvitation inv = new PartnerInvitation(p.getId(), normalized, role, createdBy);
        invitations.save(inv);
        sendInvitationEmail(p, inv);
        return inv;
    }

    /** Новый токен и срок, письмо уходит заново; старая ссылка больше не работает. */
    public PartnerInvitation resendInvitation(UUID partnerId, UUID invitationId) {
        PartnerInvitation inv = ownInvitation(partnerId, invitationId);
        PartnerInvitation.Status status = inv.getStatus();
        if (status == PartnerInvitation.Status.ACCEPTED || status == PartnerInvitation.Status.REVOKED) {
            throw new ConflictException("INVITATION_CLOSED", "Приглашение уже принято или отозвано");
        }
        Partner p = partners.findById(partnerId)
                .orElseThrow(() -> new NotFoundException("Partner", partnerId.toString()));
        inv.renew();
        invitations.save(inv);
        sendInvitationEmail(p, inv);
        return inv;
    }

    /** Отозвать ещё не принятое приглашение. Повторный отзыв — не ошибка. */
    public void revokeInvitation(UUID partnerId, UUID invitationId) {
        PartnerInvitation inv = ownInvitation(partnerId, invitationId);
        PartnerInvitation.Status status = inv.getStatus();
        if (status == PartnerInvitation.Status.REVOKED) return;
        if (status == PartnerInvitation.Status.ACCEPTED) {
            throw new ConflictException("INVITATION_CLOSED",
                    "Приглашение уже принято — отключите сотрудника в списке команды");
        }
        inv.revoke();
        invitations.save(inv);
    }

    // ────────────────────────── приглашения (по ссылке) ──────────────────────────

    @Transactional(readOnly = true)
    public InvitationView invitationInfo(String token) {
        PartnerInvitation inv = invitations.findByToken(token)
                .orElseThrow(() -> new NotFoundException("Invitation", "token"));
        String partnerName = partners.findById(inv.getPartnerId()).map(Partner::getName).orElse("");
        PartnerInvitation.Status status = inv.effectiveStatus();
        boolean accountExists = false;
        if (status == PartnerInvitation.Status.PENDING) {
            try {
                FindAccountByEmailResponse found = auth.findAccountByEmail(inv.getEmail());
                accountExists = found.getExists();
            } catch (RuntimeException e) {
                // Страница приглашения важнее подсказки: регистрация всё равно
                // ответит ACCOUNT_EXISTS, если аккаунт есть.
                log.warn("Account lookup for invitation {} failed: {}", inv.getId(), e.getMessage());
            }
        }
        return new InvitationView(partnerName, inv.getEmail(), inv.getRole(), status,
                inv.getExpiresAt(), accountExists);
    }

    /**
     * Новый человек: заводим аккаунт по приглашению (email подтверждён — ссылка
     * пришла на него) и сразу делаем сотрудником.
     *
     * @return email, под которым теперь можно войти
     */
    public String registerByInvitation(String token, String firstName, String lastName, String password) {
        PartnerInvitation inv = usableInvitation(token);
        CreatePartnerStaffResponse created = auth.createStaff(inv.getEmail(), password, firstName, lastName,
                inv.getPartnerId().toString(), inv.getRole().name());
        if (!created.getOk()) {
            switch (created.getCode()) {
                case "EMAIL_EXISTS" ->
                        throw new ConflictException("ACCOUNT_EXISTS", "Аккаунт с этим email уже есть — войдите");
                case "PASSWORD_REJECTED" -> throw new FoodSaveException("PASSWORD_REJECTED", created.getMessage());
                default -> {
                    log.warn("Staff account for invitation {} not created: {}", inv.getId(), created.getCode());
                    throw new FoodSaveException("ACCOUNT_CREATE_FAILED",
                            created.getMessage().isBlank() ? "Не удалось создать аккаунт" : created.getMessage());
                }
            }
        }
        bindStaff(inv, UUID.fromString(created.getUserId()));
        log.info("Invitation {} accepted by a new account", inv.getId());
        return inv.getEmail();
    }

    /**
     * Принять приглашение уже существующим аккаунтом — под которым человек
     * сейчас вошёл. Email из токена должен совпасть с адресом приглашения:
     * ссылку могли переслать.
     */
    public PartnerStaff acceptInvitation(String token, UUID keycloakUserId, String jwtEmail) {
        PartnerInvitation inv = usableInvitation(token);
        if (jwtEmail == null || !jwtEmail.trim().equalsIgnoreCase(inv.getEmail())) {
            throw new InvitationEmailMismatchException();
        }
        // Пользователь уже staff в другом партнёре? — отбить (один user — один партнёр)
        staff.findByKeycloakUserIdAndActiveTrue(keycloakUserId).ifPresent(s -> {
            if (s.getPartnerId().equals(inv.getPartnerId())) {
                throw new ConflictException("ALREADY_STAFF", "Вы уже в команде этого заведения");
            }
            throw new ConflictException("User is already staff of another partner");
        });
        grantOrThrow(keycloakUserId, inv.getPartnerId(), inv.getRole());
        PartnerStaff member = bindStaff(inv, keycloakUserId);
        log.info("Invitation {} accepted by keycloak user {}", inv.getId(), keycloakUserId);
        return member;
    }

    // ────────────────────────── сотрудники ──────────────────────────

    @Transactional(readOnly = true)
    public List<PartnerStaff> listActive(UUID partnerId) {
        return staff.findByPartnerIdAndActiveTrue(partnerId);
    }

    public PartnerStaff changeRole(UUID partnerId, UUID staffId, PartnerStaff.Role newRole) {
        PartnerStaff s = staff.findById(staffId)
                .orElseThrow(() -> new NotFoundException("PartnerStaff", staffId.toString()));
        if (!s.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Staff belongs to another partner");
        }
        if (s.getRole() == PartnerStaff.Role.PARTNER_OWNER) {
            throw new ConflictException("Cannot change OWNER role");
        }
        if (newRole == PartnerStaff.Role.PARTNER_OWNER) {
            throw new FoodSaveException("BAD_REQUEST", "Сотрудника нельзя сделать владельцем");
        }
        if (!s.isActive()) {
            throw new ConflictException("STAFF_INACTIVE", "Сотрудник отключён — пригласите его заново");
        }
        if (s.getRole() == newRole) return s;
        // Сначала роли в Keycloak: права в токене определяют они, а не эта таблица.
        grantOrThrow(s.getKeycloakUserId(), partnerId, newRole);
        s.changeRole(newRole);
        staff.save(s);
        return s;
    }

    public void deactivate(UUID partnerId, UUID staffId) {
        PartnerStaff s = staff.findById(staffId)
                .orElseThrow(() -> new NotFoundException("PartnerStaff", staffId.toString()));
        if (!s.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Staff belongs to another partner");
        }
        if (s.getRole() == PartnerStaff.Role.PARTNER_OWNER) {
            throw new ConflictException("Cannot deactivate OWNER");
        }
        if (!s.isActive()) return;
        // Сначала забираем доступ в Keycloak: не вышло — сотрудник остаётся в списке,
        // и владелец видит ошибку, а не «удалённого», который продолжает работать.
        StaffAccessResult revoked = auth.revokeStaff(s.getKeycloakUserId().toString(), partnerId.toString());
        if (!revoked.getOk()) {
            log.warn("Revoke of staff {} in Keycloak failed: {}", staffId, revoked.getCode());
            throw new FoodSaveException("STAFF_REVOKE_FAILED",
                    revoked.getMessage().isBlank() ? "Не удалось отключить доступ сотрудника" : revoked.getMessage());
        }
        s.deactivate();
        staff.save(s);
    }

    @Transactional(readOnly = true)
    public List<PartnerInvitation> listPending(UUID partnerId) {
        return invitations.findByPartnerIdAndStatus(partnerId, PartnerInvitation.Status.PENDING.name());
    }

    // ────────────────────────── внутреннее ──────────────────────────

    /** Ссылка из письма ведёт на партнёрский веб: {@code /invite/{token}}. */
    String invitationLink(String token) {
        return partnerWebUrl + "/invite/" + token;
    }

    static String roleTitle(PartnerStaff.Role role) {
        return role == PartnerStaff.Role.PARTNER_MANAGER ? "Менеджер" : "Сотрудник";
    }

    private void sendInvitationEmail(Partner p, PartnerInvitation inv) {
        SendStaffInvitationResponse sent;
        try {
            sent = auth.sendStaffInvitation(inv.getEmail(), p.getName(), roleTitle(inv.getRole()),
                    invitationLink(inv.getToken()));
        } catch (FoodSaveException e) {
            log.warn("Staff invitation {} email not sent: {}", inv.getId(), e.getMessage());
            throw new FoodSaveException("EMAIL_SEND_FAILED", "Не удалось отправить письмо — попробуйте ещё раз");
        }
        if (!sent.getOk()) {
            log.warn("Staff invitation {} email not sent: {}", inv.getId(), sent.getMessage());
            throw new FoodSaveException("EMAIL_SEND_FAILED", "Не удалось отправить письмо — попробуйте ещё раз");
        }
        log.info("Staff invitation {} emailed for partner {}", inv.getId(), p.getId());
    }

    private PartnerInvitation ownInvitation(UUID partnerId, UUID invitationId) {
        PartnerInvitation inv = invitations.findById(invitationId)
                .orElseThrow(() -> new NotFoundException("Invitation", invitationId.toString()));
        // Чужое приглашение для владельца не существует.
        if (!inv.getPartnerId().equals(partnerId)) {
            throw new NotFoundException("Invitation", invitationId.toString());
        }
        return inv;
    }

    /** Принять и зарегистрироваться можно только по живому приглашению: PENDING и не просрочено. */
    private PartnerInvitation usableInvitation(String token) {
        PartnerInvitation inv = invitations.findByToken(token)
                .orElseThrow(() -> new NotFoundException("Invitation", "token"));
        if (!inv.isUsable()) {
            throw new ConflictException("INVITATION_NOT_USABLE",
                    switch (inv.effectiveStatus()) {
                        case ACCEPTED -> "Приглашение уже принято";
                        case REVOKED -> "Приглашение отозвано";
                        default -> "Срок приглашения истёк — попросите отправить его заново";
                    });
        }
        return inv;
    }

    private void grantOrThrow(UUID keycloakUserId, UUID partnerId, PartnerStaff.Role role) {
        StaffAccessResult granted = auth.grantStaff(keycloakUserId.toString(), partnerId.toString(), role.name());
        if (granted.getOk()) return;
        if (GRANT_CONFLICTS.contains(granted.getCode())) {
            throw new ConflictException(granted.getCode(), granted.getMessage());
        }
        log.warn("Grant of {} to {} failed: {}", role, keycloakUserId, granted.getCode());
        throw new FoodSaveException("STAFF_GRANT_FAILED",
                granted.getMessage().isBlank() ? "Не удалось выдать доступ сотруднику" : granted.getMessage());
    }

    /**
     * Строка (partner_id, keycloak_user_id) уникальна: отключённого раньше
     * сотрудника включаем заново, а не вставляем дубликат.
     */
    private PartnerStaff bindStaff(PartnerInvitation inv, UUID keycloakUserId) {
        PartnerStaff member = staff.findByPartnerIdAndKeycloakUserId(inv.getPartnerId(), keycloakUserId)
                .map(existing -> {
                    existing.reactivate(inv.getRole(), inv.getCreatedBy());
                    return existing;
                })
                .orElseGet(() -> new PartnerStaff(inv.getPartnerId(), keycloakUserId, inv.getRole(),
                        inv.getCreatedBy()));
        staff.save(member);
        inv.accept(keycloakUserId);
        invitations.save(inv);
        return member;
    }
}
