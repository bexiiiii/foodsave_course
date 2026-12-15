package kz.foodsave.authservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.authservice.application.KeycloakTokenService;
import kz.foodsave.authservice.config.AuthProperties;
import kz.foodsave.authservice.infrastructure.ResendEmailSender;
import kz.foodsave.proto.auth.ActivatePartnerOwnerRequest;
import kz.foodsave.proto.auth.AdminCreatePartnerPersonRequest;
import kz.foodsave.proto.auth.AdminRemovePartnerPersonRequest;
import kz.foodsave.proto.auth.AdminSetPartnerPersonRoleRequest;
import kz.foodsave.proto.auth.AdminCreateAdminAccountRequest;
import kz.foodsave.proto.auth.AdminSetEnabledRequest;
import kz.foodsave.proto.auth.AdminSetPasswordRequest;
import kz.foodsave.proto.auth.AdminUpdatePartnerPersonRequest;
import kz.foodsave.proto.auth.ListPartnerPeopleRequest;
import kz.foodsave.proto.auth.ListPartnerPeopleResponse;
import kz.foodsave.proto.auth.PartnerPerson;
import kz.foodsave.proto.auth.PartnerPersonResult;
import kz.foodsave.proto.auth.CreatePartnerStaffRequest;
import kz.foodsave.proto.auth.CreatePartnerStaffResponse;
import kz.foodsave.proto.auth.FindAccountByEmailRequest;
import kz.foodsave.proto.auth.FindAccountByEmailResponse;
import kz.foodsave.proto.auth.GrantPartnerStaffRequest;
import kz.foodsave.proto.auth.RevokePartnerStaffRequest;
import kz.foodsave.proto.auth.SendStaffInvitationRequest;
import kz.foodsave.proto.auth.SendStaffInvitationResponse;
import kz.foodsave.proto.auth.StaffAccessResult;
import kz.foodsave.proto.auth.CreatePendingPartnerOwnerRequest;
import kz.foodsave.proto.auth.CreatePendingPartnerOwnerResponse;
import kz.foodsave.proto.auth.DiscardPendingPartnerOwnerRequest;
import kz.foodsave.proto.auth.PartnerOwnerResult;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.proto.auth.AuthServiceGrpc;
import kz.foodsave.proto.auth.GetUserRolesRequest;
import kz.foodsave.proto.auth.RolesResponse;
import kz.foodsave.proto.auth.TokenValidationResponse;
import kz.foodsave.proto.auth.ValidateTokenRequest;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.UserRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class AuthGrpcService extends AuthServiceGrpc.AuthServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(AuthGrpcService.class);

    private final JwtDecoder jwtDecoder;
    private final Keycloak admin;
    private final AuthProperties props;
    private final KeycloakTokenService keycloak;
    private final ResendEmailSender email;

    public AuthGrpcService(JwtDecoder jwtDecoder, Keycloak admin, AuthProperties props,
                           KeycloakTokenService keycloak, ResendEmailSender email) {
        this.jwtDecoder = jwtDecoder;
        this.admin = admin;
        this.props = props;
        this.keycloak = keycloak;
        this.email = email;
    }

    /** Пароль в лог не пишется ни при каком исходе. */
    @Override
    public void createPendingPartnerOwner(CreatePendingPartnerOwnerRequest req,
                                          StreamObserver<CreatePendingPartnerOwnerResponse> obs) {
        CreatePendingPartnerOwnerResponse.Builder b = CreatePendingPartnerOwnerResponse.newBuilder();
        try {
            String id = keycloak.createPendingPartnerOwner(req.getEmail(), req.getPassword(),
                    req.getFirstName(), req.getLastName(), req.getPhone(), req.getLocale(),
                    req.getApplicationId());
            b.setStatus(CreatePendingPartnerOwnerResponse.Status.OK).setKeycloakUserId(id);
        } catch (ConflictException e) {
            b.setStatus(CreatePendingPartnerOwnerResponse.Status.EMAIL_EXISTS)
                    .setMessage("Этот email уже зарегистрирован");
        } catch (FoodSaveException e) {
            boolean pwd = "PASSWORD_REJECTED".equals(e.getCode())
                    || (e.getCause() instanceof jakarta.ws.rs.BadRequestException);
            b.setStatus(pwd ? CreatePendingPartnerOwnerResponse.Status.PASSWORD_REJECTED
                            : CreatePendingPartnerOwnerResponse.Status.FAILED)
                    .setMessage(pwd ? "Пароль должен содержать не менее 8 символов и не совпадать с email"
                            : "Не удалось создать аккаунт");
            log.warn("CreatePendingPartnerOwner failed: {}", e.getCode());
        } catch (Exception e) {
            b.setStatus(CreatePendingPartnerOwnerResponse.Status.FAILED).setMessage("Не удалось создать аккаунт");
            log.warn("CreatePendingPartnerOwner failed: {}", e.getClass().getSimpleName());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void activatePartnerOwner(ActivatePartnerOwnerRequest req, StreamObserver<PartnerOwnerResult> obs) {
        PartnerOwnerResult.Builder b = PartnerOwnerResult.newBuilder();
        try {
            String mail = keycloak.activatePartnerOwner(req.getKeycloakUserId(), req.getPartnerId());
            b.setOk(true).setEmail(mail == null ? "" : mail);
            String name = req.getPartnerName().isBlank() ? "Ваше заведение" : "«" + req.getPartnerName() + "»";
            email.sendNotice(mail, "Заведение подключено к FoodSave",
                    "Заведение подключено",
                    name + " подключено к FoodSave. Войдите в приложение FoodSave Partner "
                            + "с email " + mail + " и паролем, который вы указали в заявке.");
        } catch (FoodSaveException e) {
            b.setOk(false).setMessage(e.getMessage());
            log.warn("ActivatePartnerOwner {} failed: {}", req.getKeycloakUserId(), e.getCode());
        } catch (Exception e) {
            b.setOk(false).setMessage("Не удалось включить аккаунт владельца");
            log.warn("ActivatePartnerOwner {} failed: {}", req.getKeycloakUserId(), e.getMessage());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void discardPendingPartnerOwner(DiscardPendingPartnerOwnerRequest req,
                                           StreamObserver<PartnerOwnerResult> obs) {
        PartnerOwnerResult.Builder b = PartnerOwnerResult.newBuilder();
        try {
            String mail = keycloak.discardPendingPartnerOwner(req.getKeycloakUserId());
            b.setOk(true).setEmail(mail == null ? "" : mail);
            if (mail != null) {
                String name = req.getPartnerName().isBlank() ? "вашего заведения" : "«" + req.getPartnerName() + "»";
                email.sendNotice(mail, "Заявка в FoodSave отклонена", "Заявка отклонена",
                        "Заявку на подключение " + name + " отклонили.\nПричина: " + req.getReason()
                                + "\n\nЕсли это ошибка — напишите нам на info@foodsave.kz или подайте заявку заново.");
            }
        } catch (FoodSaveException e) {
            b.setOk(false).setMessage(e.getMessage());
            log.warn("DiscardPendingPartnerOwner {} failed: {}", req.getKeycloakUserId(), e.getCode());
        } catch (Exception e) {
            b.setOk(false).setMessage("Не удалось удалить аккаунт заявителя");
            log.warn("DiscardPendingPartnerOwner {} failed: {}", req.getKeycloakUserId(), e.getMessage());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    // ────────────────────────── сотрудники заведения ──────────────────────────

    @Override
    public void findAccountByEmail(FindAccountByEmailRequest req, StreamObserver<FindAccountByEmailResponse> obs) {
        FindAccountByEmailResponse.Builder b = FindAccountByEmailResponse.newBuilder();
        try {
            String login = req.getEmail().trim().toLowerCase(java.util.Locale.ROOT);
            if (!login.isBlank()) {
                keycloak.findByEmail(login).or(() -> keycloak.findByUsername(login))
                        .ifPresent(u -> b.setExists(true).setUserId(u.getId()));
            }
            obs.onNext(b.build());
            obs.onCompleted();
        } catch (Exception e) {
            // «Нет аккаунта» на сбое Keycloak привёл бы к попытке завести дубликат — отдаём ошибку.
            log.warn("FindAccountByEmail failed: {}", e.getMessage());
            obs.onError(io.grpc.Status.UNAVAILABLE.withDescription("keycloak lookup failed").asRuntimeException());
        }
    }

    /** Пароль в лог не пишется ни при каком исходе. */
    @Override
    public void createPartnerStaff(CreatePartnerStaffRequest req, StreamObserver<CreatePartnerStaffResponse> obs) {
        CreatePartnerStaffResponse.Builder b = CreatePartnerStaffResponse.newBuilder();
        try {
            String id = keycloak.createPartnerStaff(req.getEmail(), req.getPassword(), req.getFirstName(),
                    req.getLastName(), req.getPartnerId(), req.getRole());
            b.setOk(true).setUserId(id);
        } catch (ConflictException e) {
            b.setOk(false).setCode("EMAIL_EXISTS").setMessage("Аккаунт с этим email уже есть — войдите");
        } catch (FoodSaveException e) {
            boolean pwd = "PASSWORD_REJECTED".equals(e.getCode())
                    || (e.getCause() instanceof jakarta.ws.rs.BadRequestException);
            b.setOk(false).setCode(pwd ? "PASSWORD_REJECTED" : "FAILED")
                    .setMessage(pwd ? "Пароль должен содержать не менее 8 символов и не совпадать с email"
                            : "Не удалось создать аккаунт");
            log.warn("CreatePartnerStaff failed: {}", e.getCode());
        } catch (Exception e) {
            b.setOk(false).setCode("FAILED").setMessage("Не удалось создать аккаунт");
            log.warn("CreatePartnerStaff failed: {}", e.getClass().getSimpleName());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void grantPartnerStaff(GrantPartnerStaffRequest req, StreamObserver<StaffAccessResult> obs) {
        StaffAccessResult.Builder b = StaffAccessResult.newBuilder();
        try {
            keycloak.grantPartnerStaff(req.getKeycloakUserId(), req.getPartnerId(), req.getRole());
            b.setOk(true);
        } catch (FoodSaveException e) {
            b.setOk(false).setCode(e.getCode()).setMessage(e.getMessage());
            log.warn("GrantPartnerStaff {} failed: {}", req.getKeycloakUserId(), e.getCode());
        } catch (Exception e) {
            b.setOk(false).setCode("FAILED").setMessage("Не удалось выдать доступ сотруднику");
            log.warn("GrantPartnerStaff {} failed: {}", req.getKeycloakUserId(), e.getMessage());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void revokePartnerStaff(RevokePartnerStaffRequest req, StreamObserver<StaffAccessResult> obs) {
        StaffAccessResult.Builder b = StaffAccessResult.newBuilder();
        try {
            keycloak.revokePartnerStaff(req.getKeycloakUserId(), req.getPartnerId());
            b.setOk(true);
        } catch (FoodSaveException e) {
            b.setOk(false).setCode(e.getCode()).setMessage(e.getMessage());
            log.warn("RevokePartnerStaff {} failed: {}", req.getKeycloakUserId(), e.getCode());
        } catch (Exception e) {
            b.setOk(false).setCode("FAILED").setMessage("Не удалось отключить доступ сотрудника");
            log.warn("RevokePartnerStaff {} failed: {}", req.getKeycloakUserId(), e.getMessage());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void sendStaffInvitation(SendStaffInvitationRequest req, StreamObserver<SendStaffInvitationResponse> obs) {
        SendStaffInvitationResponse.Builder b = SendStaffInvitationResponse.newBuilder();
        try {
            email.sendStaffInvitation(req.getEmail(), req.getPartnerName(), req.getRoleTitle(), req.getLink());
            b.setOk(true);
        } catch (FoodSaveException e) {
            b.setOk(false).setMessage(e.getMessage());
        } catch (Exception e) {
            b.setOk(false).setMessage("Не удалось отправить письмо");
            log.warn("SendStaffInvitation failed: {}", e.getMessage());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    // ────────────────────────── люди заведения (админка) ──────────────────────────

    /** Коды, текст которых можно показать админу как есть; остальное — FAILED с общим текстом. */
    private static final java.util.Set<String> PERSON_CODES = java.util.Set.of(
            "ACCOUNT_EXISTS", "PASSWORD_REJECTED", "CONTACT_REQUIRED", "BAD_PHONE", "BAD_ROLE",
            "BAD_STAFF_ROLE", "USER_NOT_FOUND", "PROTECTED_ACCOUNT", "OTHER_PARTNER", "UPDATE_REJECTED");

    @Override
    public void listPartnerPeople(ListPartnerPeopleRequest req, StreamObserver<ListPartnerPeopleResponse> obs) {
        try {
            ListPartnerPeopleResponse.Builder b = ListPartnerPeopleResponse.newBuilder();
            keycloak.listPartnerPeople(req.getPartnerId(), req.getUserIdsList())
                    .forEach(p -> b.addPeople(toProto(p)));
            obs.onNext(b.build());
            obs.onCompleted();
        } catch (Exception e) {
            // Пустой список на сбое Keycloak выглядел бы как «в заведении никого» — отдаём ошибку.
            log.warn("ListPartnerPeople {} failed: {}", req.getPartnerId(), e.getMessage());
            obs.onError(io.grpc.Status.UNAVAILABLE.withDescription("keycloak lookup failed").asRuntimeException());
        }
    }

    /** Пароль в лог не пишется ни при каком исходе. */
    @Override
    public void adminCreatePartnerPerson(AdminCreatePartnerPersonRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            String id = keycloak.adminCreatePartnerPerson(req.getPartnerId(), req.getFirstName(), req.getLastName(),
                    req.getEmail(), req.getPhone(), req.getPassword(), req.getRole());
            // user_id нужен partner-service всегда: по нему пишется строка partner_staff.
            b.setOk(true).setPerson(keycloak.partnerPerson(id).map(AuthGrpcService::toProto)
                    .orElse(PartnerPerson.newBuilder().setUserId(id).build()));
        } catch (Exception e) {
            personFailure(b, e, "Не удалось создать аккаунт", "AdminCreatePartnerPerson", req.getPartnerId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void adminUpdatePartnerPerson(AdminUpdatePartnerPersonRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            keycloak.adminUpdatePartnerPerson(req.getUserId(), req.getFirstName(), req.getLastName(),
                    req.getEmail(), req.getPhone());
            b.setOk(true);
            keycloak.partnerPerson(req.getUserId()).ifPresent(p -> b.setPerson(toProto(p)));
        } catch (Exception e) {
            personFailure(b, e, "Не удалось изменить аккаунт", "AdminUpdatePartnerPerson", req.getUserId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    /** Пароль в лог не пишется ни при каком исходе. */
    @Override
    public void adminSetPassword(AdminSetPasswordRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            keycloak.adminSetPassword(req.getUserId(), req.getPassword());
            b.setOk(true);
        } catch (Exception e) {
            personFailure(b, e, "Не удалось сменить пароль", "AdminSetPassword", req.getUserId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void adminSetEnabled(AdminSetEnabledRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            keycloak.adminSetEnabled(req.getUserId(), req.getEnabled());
            b.setOk(true);
        } catch (Exception e) {
            personFailure(b, e, req.getEnabled() ? "Не удалось включить вход" : "Не удалось отключить вход",
                    "AdminSetEnabled", req.getUserId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void adminRemovePartnerPerson(AdminRemovePartnerPersonRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            keycloak.adminRemovePartnerPerson(req.getUserId(), req.getPartnerId());
            b.setOk(true);
        } catch (Exception e) {
            personFailure(b, e, "Не удалось убрать человека из заведения", "AdminRemovePartnerPerson", req.getUserId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void adminSetPartnerPersonRole(AdminSetPartnerPersonRoleRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            keycloak.adminSetPartnerPersonRole(req.getUserId(), req.getPartnerId(), req.getRole());
            b.setOk(true);
            keycloak.partnerPerson(req.getUserId()).ifPresent(p -> b.setPerson(toProto(p)));
        } catch (Exception e) {
            personFailure(b, e, "Не удалось сменить роль", "AdminSetPartnerPersonRole", req.getUserId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    /** Пароль в лог не пишется ни при каком исходе. */
    @Override
    public void adminCreateAdminAccount(AdminCreateAdminAccountRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            String id = keycloak.adminCreateAdminAccount(req.getFirstName(), req.getLastName(),
                    req.getEmail(), req.getPhone(), req.getPassword());
            b.setOk(true).setPerson(PartnerPerson.newBuilder().setUserId(id)
                    .setEmail(req.getEmail().trim().toLowerCase(java.util.Locale.ROOT)).build());
        } catch (Exception e) {
            personFailure(b, e, "Не удалось создать администратора", "AdminCreateAdminAccount", "-");
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void adminSetAdminEnabled(AdminSetEnabledRequest req, StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            keycloak.adminSetAdminEnabled(req.getUserId(), req.getEnabled());
            b.setOk(true);
        } catch (Exception e) {
            personFailure(b, e, "Не удалось изменить вход администратора", "AdminSetAdminEnabled", req.getUserId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void adminUpdateCustomerAccount(kz.foodsave.proto.auth.AdminUpdateCustomerAccountRequest req,
                                           StreamObserver<PartnerPersonResult> obs) {
        PartnerPersonResult.Builder b = PartnerPersonResult.newBuilder();
        try {
            keycloak.adminUpdateCustomerAccount(req.getUserId(), req.getFirstName(), req.getLastName(),
                    req.getEmail(), req.getPhone(), req.getPreviousPhone());
            b.setOk(true);
        } catch (Exception e) {
            personFailure(b, e, "Не удалось изменить аккаунт покупателя", "AdminUpdateCustomerAccount", req.getUserId());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    private static void personFailure(PartnerPersonResult.Builder b, Exception e, String fallback,
                                      String rpc, String subject) {
        if (e instanceof FoodSaveException fe && PERSON_CODES.contains(fe.getCode())) {
            String code = "BAD_STAFF_ROLE".equals(fe.getCode()) ? "BAD_ROLE" : fe.getCode();
            b.setOk(false).setCode(code).setMessage(fe.getMessage() == null ? fallback : fe.getMessage());
        } else {
            b.setOk(false).setCode("FAILED").setMessage(fallback);
        }
        log.warn("{} {} failed: {}", rpc, subject,
                e instanceof FoodSaveException f ? f.getCode() : e.getClass().getSimpleName());
    }

    private static PartnerPerson toProto(KeycloakTokenService.PartnerPersonView p) {
        return PartnerPerson.newBuilder()
                .setUserId(nz(p.userId()))
                .setUsername(nz(p.username()))
                .setFirstName(nz(p.firstName()))
                .setLastName(nz(p.lastName()))
                .setEmail(nz(p.email()))
                .setPhone(nz(p.phone()))
                .setEnabled(p.enabled())
                .setPartnerId(nz(p.partnerId()))
                .addAllRoles(p.roles())
                .setCreatedAtMillis(p.createdAtMillis())
                .setLastLoginAtMillis(p.lastLoginAtMillis())
                .build();
    }

    private static String nz(String v) { return v == null ? "" : v; }

    @Override
    public void validateToken(ValidateTokenRequest req, StreamObserver<TokenValidationResponse> obs) {
        TokenValidationResponse.Builder b = TokenValidationResponse.newBuilder();
        try {
            Jwt jwt = jwtDecoder.decode(req.getToken());
            b.setValid(true)
                    .setUserId(jwt.getSubject() == null ? "" : jwt.getSubject())
                    .setFoodsaveId(stringClaim(jwt, "foodsave_id"))
                    .setExpiresAtUnix(jwt.getExpiresAt() == null ? 0 : jwt.getExpiresAt().getEpochSecond())
                    .addAllRoles(extractRoles(jwt));
        } catch (JwtException e) {
            log.debug("ValidateToken failed: {}", e.getMessage());
            b.setValid(false);
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void getUserRoles(GetUserRolesRequest req, StreamObserver<RolesResponse> obs) {
        RolesResponse.Builder b = RolesResponse.newBuilder();
        try {
            List<String> roles = admin.realm(props.keycloak().realm())
                    .users().get(req.getUserId())
                    .roles().realmLevel().listEffective()
                    .stream().map(r -> r.getName()).toList();
            b.addAllRoles(roles);
        } catch (Exception e) {
            log.warn("GetUserRoles failed for {}: {}", req.getUserId(), e.getMessage());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    private static String stringClaim(Jwt jwt, String name) {
        Object v = jwt.getClaims().get(name);
        return v == null ? "" : v.toString();
    }

    @SuppressWarnings("unchecked")
    private static List<String> extractRoles(Jwt jwt) {
        Map<String, Object> realmAccess = (Map<String, Object>) jwt.getClaims().get("realm_access");
        if (realmAccess == null) return List.of();
        Object roles = realmAccess.get("roles");
        if (roles instanceof List<?> l) return l.stream().map(Object::toString).toList();
        return List.of();
    }
}
