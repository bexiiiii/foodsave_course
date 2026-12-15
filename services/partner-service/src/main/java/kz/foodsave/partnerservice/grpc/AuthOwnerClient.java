package kz.foodsave.partnerservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.auth.ActivatePartnerOwnerRequest;
import kz.foodsave.proto.auth.AdminCreatePartnerPersonRequest;
import kz.foodsave.proto.auth.AdminRemovePartnerPersonRequest;
import kz.foodsave.proto.auth.AdminSetPartnerPersonRoleRequest;
import kz.foodsave.proto.auth.AdminSetEnabledRequest;
import kz.foodsave.proto.auth.AdminSetPasswordRequest;
import kz.foodsave.proto.auth.AdminUpdatePartnerPersonRequest;
import kz.foodsave.proto.auth.ListPartnerPeopleRequest;
import kz.foodsave.proto.auth.ListPartnerPeopleResponse;
import kz.foodsave.proto.auth.PartnerPersonResult;
import kz.foodsave.proto.auth.AuthServiceGrpc;
import kz.foodsave.proto.auth.CreatePartnerStaffRequest;
import kz.foodsave.proto.auth.CreatePartnerStaffResponse;
import kz.foodsave.proto.auth.CreatePendingPartnerOwnerRequest;
import kz.foodsave.proto.auth.CreatePendingPartnerOwnerResponse;
import kz.foodsave.proto.auth.DiscardPendingPartnerOwnerRequest;
import kz.foodsave.proto.auth.FindAccountByEmailRequest;
import kz.foodsave.proto.auth.FindAccountByEmailResponse;
import kz.foodsave.proto.auth.GrantPartnerStaffRequest;
import kz.foodsave.proto.auth.RevokePartnerStaffRequest;
import kz.foodsave.proto.auth.SendStaffInvitationRequest;
import kz.foodsave.proto.auth.SendStaffInvitationResponse;
import kz.foodsave.proto.auth.StaffAccessResult;
import kz.foodsave.proto.auth.PartnerOwnerResult;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Аккаунты владельцев из заявок «Подключить заведение» и сотрудников по
 * приглашениям — в auth-service по gRPC.
 * Пароль проходит транзитом в Keycloak и нигде здесь не сохраняется и не логируется.
 */
@Component
public class AuthOwnerClient {

    private static final long DEADLINE_SECONDS = 15;

    private final String target;
    private ManagedChannel channel;
    private AuthServiceGrpc.AuthServiceBlockingStub stub;

    public AuthOwnerClient(@Value("${foodsave.grpc.client.auth:localhost:9081}") String target) {
        this.target = target;
    }

    @PostConstruct
    void init() {
        channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        stub = AuthServiceGrpc.newBlockingStub(channel);
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        if (channel != null) channel.shutdown().awaitTermination(3, TimeUnit.SECONDS);
    }

    public CreatePendingPartnerOwnerResponse createPendingOwner(String email, String password, String firstName,
                                                                String lastName, String phone, String locale,
                                                                String applicationId) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .createPendingPartnerOwner(CreatePendingPartnerOwnerRequest.newBuilder()
                            .setEmail(email).setPassword(password)
                            .setFirstName(nz(firstName)).setLastName(nz(lastName))
                            .setPhone(nz(phone)).setLocale(nz(locale))
                            .setApplicationId(applicationId).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public PartnerOwnerResult activateOwner(String keycloakUserId, String partnerId, String partnerName) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .activatePartnerOwner(ActivatePartnerOwnerRequest.newBuilder()
                            .setKeycloakUserId(keycloakUserId).setPartnerId(partnerId)
                            .setPartnerName(nz(partnerName)).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public PartnerOwnerResult discardPendingOwner(String keycloakUserId, String reason, String partnerName) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .discardPendingPartnerOwner(DiscardPendingPartnerOwnerRequest.newBuilder()
                            .setKeycloakUserId(keycloakUserId).setReason(nz(reason))
                            .setPartnerName(nz(partnerName)).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    // ────────────────────────── сотрудники заведения ──────────────────────────

    public FindAccountByEmailResponse findAccountByEmail(String email) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .findAccountByEmail(FindAccountByEmailRequest.newBuilder().setEmail(nz(email)).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    /** {@code role} — PARTNER_STAFF или PARTNER_MANAGER. */
    public CreatePartnerStaffResponse createStaff(String email, String password, String firstName,
                                                  String lastName, String partnerId, String role) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .createPartnerStaff(CreatePartnerStaffRequest.newBuilder()
                            .setEmail(email).setPassword(password)
                            .setFirstName(nz(firstName)).setLastName(nz(lastName))
                            .setPartnerId(partnerId).setRole(role).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public StaffAccessResult grantStaff(String keycloakUserId, String partnerId, String role) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .grantPartnerStaff(GrantPartnerStaffRequest.newBuilder()
                            .setKeycloakUserId(keycloakUserId).setPartnerId(partnerId)
                            .setRole(role).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public StaffAccessResult revokeStaff(String keycloakUserId, String partnerId) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .revokePartnerStaff(RevokePartnerStaffRequest.newBuilder()
                            .setKeycloakUserId(keycloakUserId).setPartnerId(partnerId).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public SendStaffInvitationResponse sendStaffInvitation(String email, String partnerName,
                                                           String roleTitle, String link) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .sendStaffInvitation(SendStaffInvitationRequest.newBuilder()
                            .setEmail(email).setPartnerName(nz(partnerName))
                            .setRoleTitle(nz(roleTitle)).setLink(link).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    // ────────────────────────── люди заведения (админка) ──────────────────────────

    /** Аккаунты заведения из Keycloak; {@code userIds} — владелец и строки partner_staff, даже отвязанные. */
    public ListPartnerPeopleResponse listPartnerPeople(String partnerId, java.util.Collection<String> userIds) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .listPartnerPeople(ListPartnerPeopleRequest.newBuilder()
                            .setPartnerId(partnerId).addAllUserIds(userIds).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    /** {@code role} — OWNER, MANAGER или STAFF. Пароль только транзитом. */
    public PartnerPersonResult adminCreatePerson(String partnerId, String firstName, String lastName,
                                                 String email, String phone, String password, String role) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminCreatePartnerPerson(AdminCreatePartnerPersonRequest.newBuilder()
                            .setPartnerId(partnerId)
                            .setFirstName(nz(firstName)).setLastName(nz(lastName))
                            .setEmail(nz(email)).setPhone(nz(phone))
                            .setPassword(password).setRole(role).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    /** Пустое или null поле — не менять. */
    public PartnerPersonResult adminUpdatePerson(String keycloakUserId, String firstName, String lastName,
                                                 String email, String phone) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminUpdatePartnerPerson(AdminUpdatePartnerPersonRequest.newBuilder()
                            .setUserId(keycloakUserId)
                            .setFirstName(nz(firstName)).setLastName(nz(lastName))
                            .setEmail(nz(email)).setPhone(nz(phone)).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public PartnerPersonResult adminSetPassword(String keycloakUserId, String password) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminSetPassword(AdminSetPasswordRequest.newBuilder()
                            .setUserId(keycloakUserId).setPassword(password).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public PartnerPersonResult adminSetEnabled(String keycloakUserId, boolean enabled) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminSetEnabled(AdminSetEnabledRequest.newBuilder()
                            .setUserId(keycloakUserId).setEnabled(enabled).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public PartnerPersonResult adminRemovePerson(String keycloakUserId, String partnerId) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminRemovePartnerPerson(AdminRemovePartnerPersonRequest.newBuilder()
                            .setUserId(keycloakUserId).setPartnerId(partnerId).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    public PartnerPersonResult adminSetPersonRole(String keycloakUserId, String partnerId, String role) {
        try {
            return stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminSetPartnerPersonRole(AdminSetPartnerPersonRoleRequest.newBuilder()
                            .setUserId(keycloakUserId).setPartnerId(partnerId).setRole(role).build());
        } catch (StatusRuntimeException e) {
            throw unavailable(e);
        }
    }

    private static FoodSaveException unavailable(StatusRuntimeException e) {
        return new FoodSaveException("AUTH_UNAVAILABLE",
                "Сервис входа недоступен (" + e.getStatus().getCode() + "), попробуйте позже");
    }

    private static String nz(String v) { return v == null ? "" : v; }
}
