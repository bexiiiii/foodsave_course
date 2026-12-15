package kz.foodsave.partnerservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class StaffServiceTest {

    private static final String EMAIL = "cook@example.kz";

    private PartnerRepository partners;
    private PartnerStaffRepository staff;
    private PartnerInvitationRepository invitations;
    private AuthOwnerClient auth;
    private StaffService service;
    private Partner partner;
    private UUID owner;

    @BeforeEach
    void setUp() {
        partners = mock(PartnerRepository.class);
        staff = mock(PartnerStaffRepository.class);
        invitations = mock(PartnerInvitationRepository.class);
        auth = mock(AuthOwnerClient.class);
        // Слэш в конце адреса не должен давать «//invite».
        service = new StaffService(partners, staff, invitations, auth, "https://partner.test/");
        owner = UUID.randomUUID();
        partner = new Partner(owner, "FS-KZ-P-1", "Пекарня", "bakery", UUID.randomUUID(), "ru");
        when(partners.findById(partner.getId())).thenReturn(Optional.of(partner));
        when(invitations.findByPartnerIdAndStatus(any(), anyString())).thenReturn(List.of());
        when(staff.findByKeycloakUserIdAndActiveTrue(any())).thenReturn(Optional.empty());
        when(staff.findByPartnerIdAndKeycloakUserId(any(), any())).thenReturn(Optional.empty());
    }

    private PartnerInvitation pending(PartnerStaff.Role role) {
        PartnerInvitation inv = new PartnerInvitation(partner.getId(), EMAIL, role, owner);
        when(invitations.findByToken(inv.getToken())).thenReturn(Optional.of(inv));
        when(invitations.findById(inv.getId())).thenReturn(Optional.of(inv));
        return inv;
    }

    private static void expire(PartnerInvitation inv) {
        ReflectionTestUtils.setField(inv, "expiresAt", Instant.now().minusSeconds(60));
    }

    private void emailSent(boolean ok) {
        when(auth.sendStaffInvitation(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(SendStaffInvitationResponse.newBuilder().setOk(ok).build());
    }

    private void grantResult(boolean ok, String code) {
        when(auth.grantStaff(anyString(), anyString(), anyString()))
                .thenReturn(StaffAccessResult.newBuilder().setOk(ok).setCode(code).setMessage("нельзя").build());
    }

    // ────────────────────────── приглашение ──────────────────────────

    @Test
    void inviteSavesAndEmailsLinkToPartnerWeb() {
        emailSent(true);

        PartnerInvitation inv = service.invite(partner.getId(), " Cook@Example.kz ",
                PartnerStaff.Role.PARTNER_MANAGER, owner);

        assertEquals(EMAIL, inv.getEmail());
        verify(invitations).save(inv);
        verify(auth).sendStaffInvitation(EMAIL, "Пекарня", "Менеджер",
                "https://partner.test/invite/" + inv.getToken());
    }

    @Test
    void inviteFailsVisiblyWhenEmailIsNotSent() {
        emailSent(false);

        FoodSaveException e = assertThrows(FoodSaveException.class, () ->
                service.invite(partner.getId(), EMAIL, PartnerStaff.Role.PARTNER_STAFF, owner));

        assertEquals("EMAIL_SEND_FAILED", e.getCode());
    }

    @Test
    void inviteRejectsOwnersOwnEmail() {
        partner.setOwnerEmail(EMAIL);

        assertThrows(FoodSaveException.class, () ->
                service.invite(partner.getId(), EMAIL.toUpperCase(), PartnerStaff.Role.PARTNER_STAFF, owner));
        verify(invitations, never()).save(any());
    }

    @Test
    void resendIssuesNewTokenAndSendsAgain() {
        emailSent(true);
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);
        String oldToken = inv.getToken();
        expire(inv);

        PartnerInvitation renewed = service.resendInvitation(partner.getId(), inv.getId());

        assertNotEquals(oldToken, renewed.getToken());
        assertTrue(renewed.isUsable());
        assertEquals(PartnerInvitation.Status.PENDING, renewed.effectiveStatus());
        verify(auth).sendStaffInvitation(EMAIL, "Пекарня", "Сотрудник",
                "https://partner.test/invite/" + renewed.getToken());
    }

    @Test
    void resendOfAnotherPartnersInvitationIsNotFound() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);

        assertThrows(NotFoundException.class, () -> service.resendInvitation(UUID.randomUUID(), inv.getId()));
        verify(auth, never()).sendStaffInvitation(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void revokeClosesPendingInvitation() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);

        service.revokeInvitation(partner.getId(), inv.getId());

        assertEquals(PartnerInvitation.Status.REVOKED, inv.getStatus());
        assertFalse(inv.isUsable());
    }

    // ────────────────────────── страница по ссылке ──────────────────────────

    @Test
    void infoShowsStalePendingAsExpiredWithoutAccountLookup() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);
        expire(inv);

        StaffService.InvitationView view = service.invitationInfo(inv.getToken());

        assertEquals(PartnerInvitation.Status.EXPIRED, view.status());
        assertEquals("Пекарня", view.partnerName());
        assertFalse(view.accountExists());
        verify(auth, never()).findAccountByEmail(anyString());
    }

    @Test
    void infoTellsWhetherAccountExists() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_MANAGER);
        when(auth.findAccountByEmail(EMAIL)).thenReturn(
                FindAccountByEmailResponse.newBuilder().setExists(true).setUserId("u-1").build());

        StaffService.InvitationView view = service.invitationInfo(inv.getToken());

        assertEquals(PartnerInvitation.Status.PENDING, view.status());
        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, view.role());
        assertTrue(view.accountExists());
    }

    @Test
    void infoForUnknownTokenIsNotFound() {
        when(invitations.findByToken("nope")).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.invitationInfo("nope"));
    }

    // ────────────────────────── регистрация по приглашению ──────────────────────────

    @Test
    void registerCreatesAccountAndJoinsTeam() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);
        UUID userId = UUID.randomUUID();
        when(auth.createStaff(EMAIL, "secret-123", "Айгерим", "Садыкова",
                partner.getId().toString(), "PARTNER_STAFF"))
                .thenReturn(CreatePartnerStaffResponse.newBuilder().setOk(true).setUserId(userId.toString()).build());

        String email = service.registerByInvitation(inv.getToken(), "Айгерим", "Садыкова", "secret-123");

        assertEquals(EMAIL, email);
        assertEquals(PartnerInvitation.Status.ACCEPTED, inv.getStatus());
        ArgumentCaptor<PartnerStaff> saved = ArgumentCaptor.forClass(PartnerStaff.class);
        verify(staff).save(saved.capture());
        assertEquals(userId, saved.getValue().getKeycloakUserId());
        assertEquals(PartnerStaff.Role.PARTNER_STAFF, saved.getValue().getRole());
        assertTrue(saved.getValue().isActive());
    }

    @Test
    void registerWithExistingAccountAsksToSignIn() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);
        when(auth.createStaff(anyString(), anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(CreatePartnerStaffResponse.newBuilder().setOk(false).setCode("EMAIL_EXISTS").build());

        ConflictException e = assertThrows(ConflictException.class, () ->
                service.registerByInvitation(inv.getToken(), "А", "Б", "secret-123"));

        assertEquals("ACCOUNT_EXISTS", e.getCode());
        assertEquals(PartnerInvitation.Status.PENDING, inv.getStatus());
        verify(staff, never()).save(any());
    }

    @Test
    void registerByExpiredInvitationIsRejected() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);
        expire(inv);

        ConflictException e = assertThrows(ConflictException.class, () ->
                service.registerByInvitation(inv.getToken(), "А", "Б", "secret-123"));

        assertEquals("INVITATION_NOT_USABLE", e.getCode());
        verify(auth, never()).createStaff(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    // ────────────────────────── принятие существующим аккаунтом ──────────────────────────

    @Test
    void acceptGrantsAccessInKeycloakAndJoinsTeam() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_MANAGER);
        UUID user = UUID.randomUUID();
        grantResult(true, "");

        PartnerStaff member = service.acceptInvitation(inv.getToken(), user, "COOK@example.kz");

        assertEquals(partner.getId(), member.getPartnerId());
        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, member.getRole());
        assertEquals(PartnerInvitation.Status.ACCEPTED, inv.getStatus());
        verify(auth).grantStaff(user.toString(), partner.getId().toString(), "PARTNER_MANAGER");
    }

    @Test
    void acceptUnderAnotherEmailIsForbidden() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);

        assertThrows(StaffService.InvitationEmailMismatchException.class, () ->
                service.acceptInvitation(inv.getToken(), UUID.randomUUID(), "someone@else.kz"));
        assertThrows(StaffService.InvitationEmailMismatchException.class, () ->
                service.acceptInvitation(inv.getToken(), UUID.randomUUID(), null));
        verify(auth, never()).grantStaff(anyString(), anyString(), anyString());
        assertEquals(PartnerInvitation.Status.PENDING, inv.getStatus());
    }

    @Test
    void acceptByOwnerAccountIsConflictFromKeycloak() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);
        grantResult(false, "STAFF_IS_OWNER");

        ConflictException e = assertThrows(ConflictException.class, () ->
                service.acceptInvitation(inv.getToken(), UUID.randomUUID(), EMAIL));

        assertEquals("STAFF_IS_OWNER", e.getCode());
        verify(staff, never()).save(any());
        assertEquals(PartnerInvitation.Status.PENDING, inv.getStatus());
    }

    @Test
    void acceptWhenAlreadyStaffElsewhereIsConflict() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_STAFF);
        UUID user = UUID.randomUUID();
        when(staff.findByKeycloakUserIdAndActiveTrue(user)).thenReturn(Optional.of(
                new PartnerStaff(UUID.randomUUID(), user, PartnerStaff.Role.PARTNER_STAFF, UUID.randomUUID())));

        assertThrows(ConflictException.class, () -> service.acceptInvitation(inv.getToken(), user, EMAIL));
        verify(auth, never()).grantStaff(anyString(), anyString(), anyString());
    }

    @Test
    void reinvitedFormerStaffIsReactivatedNotDuplicated() {
        PartnerInvitation inv = pending(PartnerStaff.Role.PARTNER_MANAGER);
        UUID user = UUID.randomUUID();
        PartnerStaff former = new PartnerStaff(partner.getId(), user, PartnerStaff.Role.PARTNER_STAFF, owner);
        former.deactivate();
        when(staff.findByPartnerIdAndKeycloakUserId(partner.getId(), user)).thenReturn(Optional.of(former));
        grantResult(true, "");

        PartnerStaff member = service.acceptInvitation(inv.getToken(), user, EMAIL);

        assertSame(former, member);
        assertTrue(member.isActive());
        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, member.getRole());
    }

    // ────────────────────────── роль и отключение ──────────────────────────

    @Test
    void changeRoleUpdatesKeycloakRoles() {
        UUID user = UUID.randomUUID();
        PartnerStaff member = new PartnerStaff(partner.getId(), user, PartnerStaff.Role.PARTNER_STAFF, owner);
        when(staff.findById(member.getId())).thenReturn(Optional.of(member));
        grantResult(true, "");

        service.changeRole(partner.getId(), member.getId(), PartnerStaff.Role.PARTNER_MANAGER);

        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, member.getRole());
        verify(auth).grantStaff(user.toString(), partner.getId().toString(), "PARTNER_MANAGER");
    }

    @Test
    void changeRoleKeepsOldRoleWhenKeycloakFails() {
        PartnerStaff member = new PartnerStaff(partner.getId(), UUID.randomUUID(), PartnerStaff.Role.PARTNER_STAFF, owner);
        when(staff.findById(member.getId())).thenReturn(Optional.of(member));
        grantResult(false, "FAILED");

        assertThrows(FoodSaveException.class, () ->
                service.changeRole(partner.getId(), member.getId(), PartnerStaff.Role.PARTNER_MANAGER));
        assertEquals(PartnerStaff.Role.PARTNER_STAFF, member.getRole());
    }

    @Test
    void deactivateRevokesAccessInKeycloak() {
        UUID user = UUID.randomUUID();
        PartnerStaff member = new PartnerStaff(partner.getId(), user, PartnerStaff.Role.PARTNER_STAFF, owner);
        when(staff.findById(member.getId())).thenReturn(Optional.of(member));
        when(auth.revokeStaff(user.toString(), partner.getId().toString()))
                .thenReturn(StaffAccessResult.newBuilder().setOk(true).build());

        service.deactivate(partner.getId(), member.getId());

        assertFalse(member.isActive());
        verify(auth).revokeStaff(user.toString(), partner.getId().toString());
    }

    @Test
    void deactivateKeepsStaffActiveWhenRevokeFails() {
        PartnerStaff member = new PartnerStaff(partner.getId(), UUID.randomUUID(), PartnerStaff.Role.PARTNER_STAFF, owner);
        when(staff.findById(member.getId())).thenReturn(Optional.of(member));
        when(auth.revokeStaff(anyString(), anyString()))
                .thenReturn(StaffAccessResult.newBuilder().setOk(false).setCode("FAILED").build());

        FoodSaveException e = assertThrows(FoodSaveException.class, () ->
                service.deactivate(partner.getId(), member.getId()));

        assertEquals("STAFF_REVOKE_FAILED", e.getCode());
        assertTrue(member.isActive());
    }
}
