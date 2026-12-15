package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.partnerservice.application.PartnerService;
import kz.foodsave.partnerservice.application.StaffService;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerInvitation;
import kz.foodsave.partnerservice.domain.PartnerStaff;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.web.ApiError;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Partner Staff")
public class StaffController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(StaffController.class);

    private final StaffService staff;
    private final PartnerService partners;
    private final kz.foodsave.partnerservice.grpc.DashboardGrpcClients grpc;
    private final kz.foodsave.partnerservice.application.PartnerPeopleService people;
    private final kz.foodsave.partnerservice.grpc.AuthOwnerClient auth;

    public StaffController(StaffService staff, PartnerService partners,
                           kz.foodsave.partnerservice.grpc.DashboardGrpcClients grpc,
                           kz.foodsave.partnerservice.application.PartnerPeopleService people,
                           kz.foodsave.partnerservice.grpc.AuthOwnerClient auth) {
        this.auth = auth;
        this.grpc = grpc;
        this.people = people;
        this.staff = staff;
        this.partners = partners;
    }

    // ────────────────────────── DTOs ──────────────────────────

    public record InviteRequest(
            @NotBlank @Email String email,
            @NotBlank String role
    ) {
        PartnerStaff.Role resolvedRole() { return parseRole(role); }
    }

    public record ChangeRoleRequest(@NotBlank String role) {
        PartnerStaff.Role resolvedRole() { return parseRole(role); }
    }

    public record InvitationResponse(
            UUID id, UUID partnerId, String email, PartnerStaff.Role role,
            PartnerInvitation.Status status, Instant expiresAt
    ) {
        static InvitationResponse from(PartnerInvitation i) {
            // Просроченное PENDING отдаём как EXPIRED — по нему кабинет предлагает «Отправить ещё раз».
            // Токен ссылки владельцу не отдаём: иначе он сам зарегистрировал бы аккаунт на чужую
            // почту (она помечается подтверждённой). Ссылку получает только адресат письма.
            return new InvitationResponse(i.getId(), i.getPartnerId(), i.getEmail(),
                    i.getRole(), i.effectiveStatus(), i.getExpiresAt());
        }
    }

    /**
     * {@code email} и {@code phone} подтягиваются из user-service: в таблице
     * partner_staff лежит только keycloak-id, а списку сотрудников нужны контакты.
     * Если user-service недоступен, поля приходят пустыми, а список — всё равно.
     */
    public record StaffResponse(
            UUID id, UUID partnerId, UUID keycloakUserId,
            PartnerStaff.Role role, boolean active, Instant invitedAt,
            String foodsaveId, String email, String phone,
            /** Список сотрудников подписан именами, а не почтой. */
            String firstName, String lastName
    ) {
        static StaffResponse from(PartnerStaff s) {
            return from(s, null);
        }

        static StaffResponse from(PartnerStaff s, kz.foodsave.proto.user.UserResponse user) {
            return new StaffResponse(s.getId(), s.getPartnerId(), s.getKeycloakUserId(),
                    s.getRole(), s.isActive(), s.getInvitedAt(),
                    user == null ? null : emptyToNull(user.getFoodsaveId()),
                    user == null ? null : emptyToNull(user.getEmail()),
                    user == null ? null : emptyToNull(user.getPhone()),
                    user == null ? null : emptyToNull(user.getFirstName()),
                    user == null ? null : emptyToNull(user.getLastName()));
        }

        /**
         * Сотрудник, который ещё ни разу не входил, не имеет профиля в user-service —
         * тогда имя и логин берём из его аккаунта, иначе в списке он безымянный.
         */
        static StaffResponse from(PartnerStaff s, kz.foodsave.proto.user.UserResponse user,
                                  kz.foodsave.proto.auth.PartnerPerson account) {
            StaffResponse r = from(s, user);
            if (account == null) return r;
            return new StaffResponse(r.id(), r.partnerId(), r.keycloakUserId(), r.role(), r.active(), r.invitedAt(),
                    r.foodsaveId(),
                    r.email() != null ? r.email() : emptyToNull(account.getEmail()),
                    r.phone() != null ? r.phone() : emptyToNull(account.getPhone()),
                    r.firstName() != null ? r.firstName() : emptyToNull(account.getFirstName()),
                    r.lastName() != null ? r.lastName() : emptyToNull(account.getLastName()));
        }

        private static String emptyToNull(String value) {
            return value == null || value.isBlank() ? null : value;
        }
    }

    public record AcceptResponse(UUID partnerId, PartnerStaff.Role role, boolean active) {}

    /** Страница приглашения по ссылке из письма — открывается без входа. */
    public record InvitationInfoResponse(
            String partnerName, String email, PartnerStaff.Role role,
            PartnerInvitation.Status status, Instant expiresAt, boolean accountExists
    ) {
        static InvitationInfoResponse from(StaffService.InvitationView v) {
            return new InvitationInfoResponse(v.partnerName(), v.email(), v.role(), v.status(),
                    v.expiresAt(), v.accountExists());
        }
    }

    /** Пароль уходит транзитом в Keycloak и нигде не логируется. */
    public record RegisterRequest(
            @NotBlank(message = "Укажите имя") @Size(max = 100, message = "Имя слишком длинное") String firstName,
            @NotBlank(message = "Укажите фамилию") @Size(max = 100, message = "Фамилия слишком длинная") String lastName,
            @NotNull(message = "Укажите пароль")
            @Size(min = 8, max = 128, message = "Пароль должен быть не короче 8 символов") String password
    ) {
        @Override
        public String toString() {
            return "RegisterRequest[firstName=" + firstName + ", lastName=" + lastName + ", password=***]";
        }
    }

    public record RegisterResponse(String email) {}

    // ────────────────────────── Endpoints ──────────────────────────

    /** Аккаунты тех, у кого в профиле нет имени или почты; сбой auth-service список не роняет. */
    private java.util.Map<String, kz.foodsave.proto.auth.PartnerPerson> accountsOf(
            UUID partnerId, java.util.List<PartnerStaff> members,
            java.util.Map<String, kz.foodsave.proto.user.UserResponse> contacts) {
        java.util.List<String> nameless = members.stream()
                .map(member -> String.valueOf(member.getKeycloakUserId()))
                .filter(id -> {
                    kz.foodsave.proto.user.UserResponse u = contacts.get(id);
                    return u == null || (u.getFirstName().isBlank() && u.getLastName().isBlank())
                            || (u.getEmail().isBlank() && u.getPhone().isBlank());
                })
                .toList();
        if (nameless.isEmpty()) return java.util.Map.of();
        try {
            java.util.Map<String, kz.foodsave.proto.auth.PartnerPerson> byId = new java.util.HashMap<>();
            auth.listPartnerPeople(partnerId.toString(), nameless).getPeopleList().stream()
                    .filter(person -> nameless.contains(person.getUserId()))
                    .forEach(person -> byId.put(person.getUserId(), person));
            return byId;
        } catch (RuntimeException e) {
            log.warn("staff accounts lookup failed: {}", e.getMessage());
            return java.util.Map.of();
        }
    }

    /** Один батч-запрос на весь список, а не по вызову на строку. */
    private java.util.Map<String, kz.foodsave.proto.user.UserResponse> contactsOf(java.util.List<PartnerStaff> members) {
        if (members.isEmpty()) return java.util.Map.of();
        try {
            kz.foodsave.proto.user.GetUsersByIdsRequest.Builder req =
                    kz.foodsave.proto.user.GetUsersByIdsRequest.newBuilder();
            members.forEach(member -> req.addUserIds(String.valueOf(member.getKeycloakUserId())));
            kz.foodsave.proto.user.UsersResponse response = grpc.user()
                    .withDeadlineAfter(3, java.util.concurrent.TimeUnit.SECONDS)
                    .getUsersByIds(req.build());
            java.util.Map<String, kz.foodsave.proto.user.UserResponse> byKeycloakId = new java.util.HashMap<>();
            response.getUsersList().forEach(user -> byKeycloakId.put(user.getKeycloakId(), user));
            return byKeycloakId;
        } catch (Exception e) {
            log.warn("staff contacts lookup failed: {}", e.getMessage());
            return java.util.Map.of();
        }
    }

    /** Сотрудник с готовым входом: владелец сам задаёт логин (email или телефон) и пароль. */
    public record CreateStaffRequest(
            @NotBlank(message = "Укажите имя") @jakarta.validation.constraints.Size(max = 100) String firstName,
            @NotBlank(message = "Укажите фамилию") @jakarta.validation.constraints.Size(max = 100) String lastName,
            @Email(message = "Неверный email") @jakarta.validation.constraints.Size(max = 254) String email,
            @jakarta.validation.constraints.Size(max = 32) String phone,
            @jakarta.validation.constraints.NotNull(message = "Укажите пароль")
            @jakarta.validation.constraints.Size(min = 8, max = 128, message = "Пароль должен быть не короче 8 символов")
            String password,
            @NotBlank(message = "Укажите роль") String role
    ) {
        @Override
        public String toString() {
            return "CreateStaffRequest[email=" + email + ", phone=" + phone + ", role=" + role + ", password=***]";
        }
    }

    @Operation(summary = "Owner: create a staff account with login and password (no email invitation)")
    @PostMapping("/partners/me/staff")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<kz.foodsave.partnerservice.application.PartnerPeopleService.Person> create(
            @Valid @RequestBody CreateStaffRequest req) {
        Partner partner = partners.byKeycloakId(currentKeycloakId());   // owner only
        // Владелец заводит только менеджеров и сотрудников; второго владельца назначает FoodSave.
        PartnerStaff.Role role = parseRole(req.role());
        if (role == PartnerStaff.Role.PARTNER_OWNER) {
            throw new kz.foodsave.shared.domain.exception.FoodSaveException("FORBIDDEN", "Владельца назначает FoodSave");
        }
        return ResponseEntity.ok(people.create(partner.getId(), req.firstName(), req.lastName(), req.email(),
                req.phone(), req.password(), role == PartnerStaff.Role.PARTNER_MANAGER ? "MANAGER" : "STAFF"));
    }

    @Operation(summary = "Owner: invite new staff member by email")
    @PostMapping("/partners/me/staff/invite")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<InvitationResponse> invite(@Valid @RequestBody InviteRequest req) {
        UUID keycloakId = currentKeycloakId();
        Partner partner = partners.byKeycloakId(keycloakId);   // owner only
        UUID createdBy = keycloakId;
        PartnerInvitation inv = staff.invite(partner.getId(), req.email(), req.resolvedRole(), createdBy);
        return ResponseEntity.ok(InvitationResponse.from(inv));
    }

    @Operation(summary = "Owner: resend invitation email (new link, new 72h term)")
    @PostMapping("/partners/me/staff/invitations/{id}/resend")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<InvitationResponse> resend(@PathVariable UUID id) {
        UUID partnerId = partners.byKeycloakId(currentKeycloakId()).getId();
        return ResponseEntity.ok(InvitationResponse.from(staff.resendInvitation(partnerId, id)));
    }

    @Operation(summary = "Owner: revoke pending invitation")
    @DeleteMapping("/partners/me/staff/invitations/{id}")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<Void> revokeInvitation(@PathVariable UUID id) {
        UUID partnerId = partners.byKeycloakId(currentKeycloakId()).getId();
        staff.revokeInvitation(partnerId, id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Public: invitation details by token from the email link")
    @GetMapping("/staff/invitations/{token}")
    public ResponseEntity<InvitationInfoResponse> invitationInfo(@PathVariable String token) {
        return ResponseEntity.ok(InvitationInfoResponse.from(staff.invitationInfo(token)));
    }

    @Operation(summary = "Public: create an account by invitation and join the team")
    @PostMapping("/staff/invitations/{token}/register")
    public ResponseEntity<RegisterResponse> register(@PathVariable String token,
                                                     @Valid @RequestBody RegisterRequest req) {
        String email = staff.registerByInvitation(token, req.firstName(), req.lastName(), req.password());
        return ResponseEntity.ok(new RegisterResponse(email));
    }

    @Operation(summary = "Accept staff invitation with the account you are signed in with")
    @PostMapping("/staff/invitations/{token}/accept")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<AcceptResponse> accept(@PathVariable String token) {
        String email = SecurityUtils.currentJwt().map(jwt -> jwt.getClaimAsString("email")).orElse(null);
        PartnerStaff s = staff.acceptInvitation(token, currentKeycloakId(), email);
        return ResponseEntity.ok(new AcceptResponse(s.getPartnerId(), s.getRole(), s.isActive()));
    }

    /** Общий обработчик отдал бы 400 — а это именно «не ваше приглашение». */
    @ExceptionHandler(StaffService.InvitationEmailMismatchException.class)
    public ResponseEntity<ApiError> emailMismatch(StaffService.InvitationEmailMismatchException e,
                                                  jakarta.servlet.http.HttpServletRequest req) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                .body(ApiError.of(e.getCode(), e.getMessage(), 403, req.getRequestURI()));
    }

    @Operation(summary = "Admin: сотрудники заведения",
            description = "Кто из людей работает в заведении: владелец и персонал с ролями.")
    @GetMapping("/admin/partners/{partnerId}/staff")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<java.util.List<StaffResponse>> adminStaff(@PathVariable UUID partnerId) {
        Partner partner = partners.byId(partnerId);
        java.util.List<PartnerStaff> members = staff.listActive(partnerId);
        java.util.Set<UUID> ids = new java.util.LinkedHashSet<>();
        ids.add(partner.getKeycloakUserId());
        members.forEach(member -> ids.add(member.getKeycloakUserId()));
        java.util.Map<String, kz.foodsave.proto.user.UserResponse> contacts = contacts().byKeycloakIds(ids);

        java.util.List<StaffResponse> result = new java.util.ArrayList<>();
        // Владелец живёт в partners.keycloak_user_id, а не в partner_staff —
        // без этой строки админ не видел бы главного человека заведения.
        boolean ownerListed = members.stream()
                .anyMatch(member -> member.getKeycloakUserId().equals(partner.getKeycloakUserId()));
        kz.foodsave.proto.user.UserResponse owner = contacts.get(String.valueOf(partner.getKeycloakUserId()));
        if (!ownerListed && (owner != null || partner.getOwnerEmail() != null)) {
            result.add(new StaffResponse(null, partnerId, partner.getKeycloakUserId(),
                    PartnerStaff.Role.PARTNER_OWNER, true, partner.getCreatedAt(),
                    owner == null ? null : StaffResponse.emptyToNull(owner.getFoodsaveId()),
                    owner == null || owner.getEmail().isBlank() ? partner.getOwnerEmail() : owner.getEmail(),
                    owner == null ? null : StaffResponse.emptyToNull(owner.getPhone()),
                    owner == null ? null : StaffResponse.emptyToNull(owner.getFirstName()),
                    owner == null ? null : StaffResponse.emptyToNull(owner.getLastName())));
        }
        members.forEach(member -> result.add(
                StaffResponse.from(member, contacts.get(String.valueOf(member.getKeycloakUserId())))));
        return ResponseEntity.ok(result);
    }

    private UserContacts contacts() {
        return new UserContacts(grpc);
    }

    @Operation(summary = "List active staff of my partner")
    @GetMapping("/partners/me/staff")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER')")
    public ResponseEntity<List<StaffResponse>> list() {
        UUID partnerId = partners.byKeycloakId(currentKeycloakId()).getId();
        java.util.List<PartnerStaff> members = staff.listActive(partnerId);
        java.util.Map<String, kz.foodsave.proto.user.UserResponse> contacts = contactsOf(members);
        java.util.Map<String, kz.foodsave.proto.auth.PartnerPerson> accounts = accountsOf(partnerId, members, contacts);
        return ResponseEntity.ok(members.stream()
                .map(member -> {
                    String id = String.valueOf(member.getKeycloakUserId());
                    return StaffResponse.from(member, contacts.get(id), accounts.get(id));
                })
                .toList());
    }

    @Operation(summary = "List pending invitations of my partner")
    @GetMapping("/partners/me/staff/invitations")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<List<InvitationResponse>> pending() {
        UUID partnerId = partners.byKeycloakId(currentKeycloakId()).getId();
        return ResponseEntity.ok(staff.listPending(partnerId).stream()
                .map(InvitationResponse::from).toList());
    }

    @Operation(summary = "Owner: change staff member role")
    @PatchMapping("/partners/me/staff/{id}")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<StaffResponse> changeRole(@PathVariable UUID id,
                                                    @Valid @RequestBody ChangeRoleRequest req) {
        UUID partnerId = partners.byKeycloakId(currentKeycloakId()).getId();
        return ResponseEntity.ok(StaffResponse.from(staff.changeRole(partnerId, id, req.resolvedRole())));
    }

    @Operation(summary = "Owner: deactivate staff (soft delete)")
    @DeleteMapping("/partners/me/staff/{id}")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<Void> deactivate(@PathVariable UUID id) {
        UUID partnerId = partners.byKeycloakId(currentKeycloakId()).getId();
        staff.deactivate(partnerId, id);
        return ResponseEntity.noContent().build();
    }

    private static UUID currentKeycloakId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }

    /** Public API names are deliberately short; database values keep the
     * PARTNER_ prefix used by security roles. */
    private static PartnerStaff.Role parseRole(String raw) {
        if (raw == null) throw new FoodSaveException("BAD_REQUEST", "Staff role is required");
        return switch (raw.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "OWNER", "PARTNER_OWNER" -> PartnerStaff.Role.PARTNER_OWNER;
            case "MANAGER", "PARTNER_MANAGER" -> PartnerStaff.Role.PARTNER_MANAGER;
            case "STAFF", "PARTNER_STAFF" -> PartnerStaff.Role.PARTNER_STAFF;
            default -> throw new FoodSaveException("BAD_REQUEST", "Unknown staff role: " + raw);
        };
    }
}
