package kz.foodsave.partnerservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerRepository;
import kz.foodsave.partnerservice.domain.PartnerStaff;
import kz.foodsave.partnerservice.domain.PartnerStaffRepository;
import kz.foodsave.partnerservice.grpc.AuthOwnerClient;
import kz.foodsave.proto.auth.ListPartnerPeopleResponse;
import kz.foodsave.proto.auth.PartnerPerson;
import kz.foodsave.proto.auth.PartnerPersonResult;
import kz.foodsave.proto.auth.StaffAccessResult;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** Люди заведения в админке: кто владелец, кто сотрудник, и что уходит в auth-service. */
class PartnerPeopleServiceTest {

    private PartnerRepository partners;
    private PartnerStaffRepository staff;
    private AuthOwnerClient auth;
    private PartnerService journal;
    private PartnerPeopleService service;
    private Partner partner;
    private UUID owner;
    private final List<PartnerPerson> accounts = new ArrayList<>();
    private final List<PartnerStaff> rows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        partners = mock(PartnerRepository.class);
        staff = mock(PartnerStaffRepository.class);
        auth = mock(AuthOwnerClient.class);
        journal = mock(PartnerService.class);
        service = new PartnerPeopleService(partners, staff, auth, journal);
        owner = UUID.randomUUID();
        partner = new Partner(owner, "FS-KZ-P-1", "Пекарня", "bakery", UUID.randomUUID(), "ru");
        when(partners.findById(partner.getId())).thenReturn(Optional.of(partner));
        when(staff.findByPartnerId(any())).thenAnswer(inv -> List.copyOf(rows));
        when(staff.findByPartnerIdAndKeycloakUserId(any(), any())).thenReturn(Optional.empty());
        when(auth.listPartnerPeople(anyString(), any()))
                .thenAnswer(inv -> ListPartnerPeopleResponse.newBuilder().addAllPeople(accounts).build());
    }

    private PartnerPerson account(UUID id, String partnerId, boolean enabled, String username, String... roles) {
        PartnerPerson a = PartnerPerson.newBuilder()
                .setUserId(id.toString()).setUsername(username).setEmail(username.contains("@") ? username : "")
                .setFirstName("Имя").setLastName("Фамилия")
                .setEnabled(enabled).setPartnerId(partnerId == null ? "" : partnerId)
                .addAllRoles(List.of(roles)).setCreatedAtMillis(1_700_000_000_000L).build();
        accounts.add(a);
        return a;
    }

    private PartnerStaff row(UUID userId, PartnerStaff.Role role, boolean active) {
        PartnerStaff r = new PartnerStaff(partner.getId(), userId, role, owner);
        if (!active) r.deactivate();
        rows.add(r);
        return r;
    }

    private String pid() {
        return partner.getId().toString();
    }

    private static PartnerPersonResult ok(PartnerPerson person) {
        return PartnerPersonResult.newBuilder().setOk(true).setPerson(person).build();
    }

    private static PartnerPersonResult ok() {
        return PartnerPersonResult.newBuilder().setOk(true).build();
    }

    private static PartnerPersonResult refused(String code, String message) {
        return PartnerPersonResult.newBuilder().setOk(false).setCode(code).setMessage(message).build();
    }

    // ────────────────────────── список ──────────────────────────

    @Test
    void listShowsOwnersFirstThenStaffAndSkipsSupportAccount() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER", "PARTNER_OWNER");
        UUID secondOwner = UUID.randomUUID();
        account(secondOwner, pid(), true, "second@example.kz", "PARTNER");
        UUID manager = UUID.randomUUID();
        account(manager, pid(), true, "manager@example.kz", "PARTNER_MANAGER", "PARTNER_STAFF");
        row(manager, PartnerStaff.Role.PARTNER_MANAGER, true);
        UUID former = UUID.randomUUID();
        account(former, "", true, "+77001234567", "CUSTOMER");
        row(former, PartnerStaff.Role.PARTNER_STAFF, false);
        UUID orphan = UUID.randomUUID();
        account(orphan, pid(), false, "cook@example.kz", "PARTNER_STAFF");
        account(UUID.randomUUID(), pid(), true, "support-" + pid(), "PARTNER", "PARTNER_OWNER");
        // Чужой покупатель с этим partner_id, но без ролей заведения — не человек заведения.
        account(UUID.randomUUID(), pid(), true, "random@example.kz", "CUSTOMER");

        List<PartnerPeopleService.Person> people = service.list(partner.getId());

        assertEquals(List.of(owner, secondOwner, manager, former, orphan),
                people.stream().map(PartnerPeopleService.Person::keycloakUserId).toList());
        assertEquals("OWNER", people.get(0).kind());
        assertEquals("PARTNER_OWNER", people.get(1).role());
        assertNull(people.get(0).staffId());
        assertEquals("STAFF", people.get(2).kind());
        assertEquals("PARTNER_MANAGER", people.get(2).role());
        assertEquals(rows.get(0).getId(), people.get(2).staffId());
        assertFalse(people.get(3).active(), "отключённая строка видна, но неактивна");
        assertEquals("+77001234567", people.get(3).login());
        assertNull(people.get(4).staffId());
        assertFalse(people.get(4).enabled());
        assertEquals("owner@example.kz", people.get(0).login());
    }

    @Test
    void ownerWithoutKeycloakAccountIsStillListed() {
        partner.setOwnerEmail("gone@example.kz");

        List<PartnerPeopleService.Person> people = service.list(partner.getId());

        assertEquals(1, people.size());
        assertEquals(owner, people.get(0).keycloakUserId());
        assertEquals("gone@example.kz", people.get(0).email());
        assertFalse(people.get(0).enabled());
    }

    @Test
    void ownerIdAndStaffRowsAreAskedFromAuthEvenWithoutPartnerId() {
        UUID former = UUID.randomUUID();
        row(former, PartnerStaff.Role.PARTNER_STAFF, false);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> ids = ArgumentCaptor.forClass(java.util.Collection.class);

        service.list(partner.getId());

        verify(auth).listPartnerPeople(eq(pid()), ids.capture());
        assertTrue(ids.getValue().containsAll(List.of(owner.toString(), former.toString())));
    }

    // ────────────────────────── создание ──────────────────────────

    @Test
    void createManagerInsertsActiveStaffRowAndWritesJournal() {
        UUID created = UUID.randomUUID();
        PartnerPerson person = PartnerPerson.newBuilder().setUserId(created.toString())
                .setUsername("+77001234567").setPhone("+77001234567").setEnabled(true).build();
        when(auth.adminCreatePerson(eq(pid()), eq("Анна"), eq("Ким"), isNull(), eq("8 700 123 45 67"),
                eq("secret123"), eq("PARTNER_MANAGER"))).thenReturn(ok(person));

        PartnerPeopleService.Person result = service.create(partner.getId(), "Анна", "Ким", " ",
                "8 700 123 45 67", "secret123", "manager");

        ArgumentCaptor<PartnerStaff> saved = ArgumentCaptor.forClass(PartnerStaff.class);
        verify(staff).save(saved.capture());
        assertEquals(created, saved.getValue().getKeycloakUserId());
        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, saved.getValue().getRole());
        assertTrue(saved.getValue().isActive());
        assertEquals("STAFF", result.kind());
        assertEquals("+77001234567", result.login());
        assertEquals(saved.getValue().getId(), result.staffId());
        verify(journal).recordEvent(eq("PARTNER_PERSON_CREATE"), eq(partner.getId()), isNull(), any());
    }

    @Test
    void createOwnerBecomesVenueOwnerWhenThereIsNone() {
        partner.setKeycloakUserId(null);
        UUID created = UUID.randomUUID();
        when(auth.adminCreatePerson(anyString(), anyString(), anyString(), anyString(), any(), anyString(),
                eq("PARTNER_OWNER")))
                .thenReturn(ok(PartnerPerson.newBuilder().setUserId(created.toString())
                        .setUsername("boss@example.kz").setEnabled(true).build()));

        PartnerPeopleService.Person result = service.create(partner.getId(), "Бек", "Ахмет", "boss@example.kz",
                null, "secret123", "OWNER");

        assertEquals(created, partner.getKeycloakUserId());
        assertEquals("OWNER", result.kind());
        assertNull(result.staffId());
        verify(staff, never()).save(any());
    }

    @Test
    void createSecondOwnerKeepsTheFirstOne() {
        when(auth.adminCreatePerson(anyString(), anyString(), anyString(), anyString(), any(), anyString(),
                anyString()))
                .thenReturn(ok(PartnerPerson.newBuilder().setUserId(UUID.randomUUID().toString()).build()));

        service.create(partner.getId(), "Бек", "Ахмет", "boss@example.kz", null, "secret123", "OWNER");

        assertEquals(owner, partner.getKeycloakUserId());
    }

    @Test
    void createNeedsEmailOrPhone() {
        FoodSaveException e = assertThrows(FoodSaveException.class, () ->
                service.create(partner.getId(), "Анна", "Ким", "", null, "secret123", "STAFF"));

        assertEquals("CONTACT_REQUIRED", e.getCode());
        verify(auth, never()).adminCreatePerson(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void createRefusesUnknownRole() {
        FoodSaveException e = assertThrows(FoodSaveException.class, () ->
                service.create(partner.getId(), "Анна", "Ким", "a@example.kz", null, "secret123", "ADMIN"));

        assertEquals("BAD_ROLE", e.getCode());
    }

    @Test
    void existingAccountIsConflict() {
        when(auth.adminCreatePerson(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(refused("ACCOUNT_EXISTS", "Аккаунт с таким email/телефоном уже есть"));

        ConflictException e = assertThrows(ConflictException.class, () ->
                service.create(partner.getId(), "Анна", "Ким", "a@example.kz", null, "secret123", "STAFF"));

        assertEquals("ACCOUNT_EXISTS", e.getCode());
        assertEquals("Аккаунт с таким email/телефоном уже есть", e.getMessage());
        verify(staff, never()).save(any());
        verify(journal, never()).recordEvent(any(), any(), any(), any());
    }

    // ────────────────────────── изменение ──────────────────────────

    @Test
    void personOfAnotherVenueIsNotFound() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        UUID stranger = UUID.randomUUID();

        PartnerPeopleService.PersonNotFoundException e = assertThrows(
                PartnerPeopleService.PersonNotFoundException.class,
                () -> service.setPassword(partner.getId(), stranger, "secret123"));

        assertEquals("PERSON_NOT_FOUND", e.getCode());
        verify(auth, never()).adminSetPassword(any(), any());
    }

    @Test
    void staffBecomesOwner() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, pid(), true, "cook@example.kz", "PARTNER_STAFF");
        PartnerStaff r = row(cook, PartnerStaff.Role.PARTNER_STAFF, true);
        when(auth.adminSetPersonRole(cook.toString(), pid(), "PARTNER_OWNER")).thenReturn(ok());

        service.update(partner.getId(), cook, null, null, null, null, "OWNER");

        verify(auth).adminSetPersonRole(cook.toString(), pid(), "PARTNER_OWNER");
        verify(staff).delete(r);
        verify(auth, never()).grantStaff(any(), any(), any());
        assertEquals(owner, partner.getKeycloakUserId());
    }

    @Test
    void ownerBecomesManagerWhenAnotherOwnerExists() {
        UUID second = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(second, pid(), true, "second@example.kz", "PARTNER");
        when(auth.adminSetPersonRole(owner.toString(), pid(), "PARTNER_MANAGER")).thenReturn(ok());

        service.update(partner.getId(), owner, null, null, null, null, "MANAGER");

        ArgumentCaptor<PartnerStaff> saved = ArgumentCaptor.forClass(PartnerStaff.class);
        verify(staff).save(saved.capture());
        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, saved.getValue().getRole());
        assertEquals(owner, saved.getValue().getKeycloakUserId());
        assertEquals(second, partner.getKeycloakUserId());
    }

    @Test
    void lastOwnerCannotBeDemoted() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");

        ConflictException e = assertThrows(ConflictException.class, () ->
                service.update(partner.getId(), owner, null, null, null, null, "STAFF"));

        assertEquals("LAST_OWNER", e.getCode());
        verify(auth, never()).adminSetPersonRole(any(), any(), any());
    }

    @Test
    void staffRoleChangeGoesThroughGrant() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, pid(), true, "cook@example.kz", "PARTNER_STAFF");
        PartnerStaff r = row(cook, PartnerStaff.Role.PARTNER_STAFF, true);
        when(auth.grantStaff(cook.toString(), pid(), "PARTNER_MANAGER"))
                .thenReturn(StaffAccessResult.newBuilder().setOk(true).build());

        service.update(partner.getId(), cook, null, null, null, null, "MANAGER");

        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, r.getRole());
        verify(staff).save(r);
        verify(auth, never()).adminUpdatePerson(any(), any(), any(), any(), any());
    }

    @Test
    void loginDataChangeIsSentToAuth() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, pid(), true, "cook@example.kz", "PARTNER_STAFF");
        row(cook, PartnerStaff.Role.PARTNER_STAFF, true);
        when(auth.adminUpdatePerson(cook.toString(), null, null, "new@example.kz", null)).thenReturn(ok());

        service.update(partner.getId(), cook, "", null, " new@example.kz ", null, null);

        verify(auth).adminUpdatePerson(cook.toString(), null, null, "new@example.kz", null);
    }

    @Test
    void takenEmailOnUpdateIsConflict() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, pid(), true, "cook@example.kz", "PARTNER_STAFF");
        row(cook, PartnerStaff.Role.PARTNER_STAFF, true);
        when(auth.adminUpdatePerson(any(), any(), any(), any(), any()))
                .thenReturn(refused("ACCOUNT_EXISTS", "Аккаунт с таким email/телефоном уже есть"));

        ConflictException e = assertThrows(ConflictException.class, () ->
                service.update(partner.getId(), cook, null, null, "owner@example.kz", null, null));

        assertEquals("ACCOUNT_EXISTS", e.getCode());
    }

    @Test
    void rejectedPasswordKeepsKeycloakReason() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        when(auth.adminSetPassword(owner.toString(), "password1"))
                .thenReturn(refused("PASSWORD_REJECTED", "Пароль не должен совпадать с логином"));

        FoodSaveException e = assertThrows(FoodSaveException.class, () ->
                service.setPassword(partner.getId(), owner, "password1"));

        assertEquals("PASSWORD_REJECTED", e.getCode());
        assertEquals("Пароль не должен совпадать с логином", e.getMessage());
        verify(journal, never()).recordEvent(any(), any(), any(), any());
    }

    @Test
    void passwordChangeIsJournaledWithoutThePassword() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        when(auth.adminSetPassword(owner.toString(), "secret123")).thenReturn(ok());

        service.setPassword(partner.getId(), owner, "secret123");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Map<String, ?>> after = ArgumentCaptor.forClass(java.util.Map.class);
        verify(journal).recordEvent(eq("PARTNER_PERSON_PASSWORD"), eq(partner.getId()), isNull(), after.capture());
        assertFalse(after.getValue().toString().contains("secret123"));
    }

    // ────────────────────────── вход вкл/выкл ──────────────────────────

    @Test
    void lastEnabledOwnerCannotBeDeactivated() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        UUID disabledOwner = UUID.randomUUID();
        account(disabledOwner, pid(), false, "old@example.kz", "PARTNER");

        ConflictException e = assertThrows(ConflictException.class, () ->
                service.deactivate(partner.getId(), owner));

        assertEquals("LAST_OWNER", e.getCode());
        verify(auth, never()).adminSetEnabled(any(), anyBoolean());
    }

    @Test
    void ownerCanBeDeactivatedWhenAnotherIsEnabled() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(UUID.randomUUID(), pid(), true, "second@example.kz", "PARTNER");
        when(auth.adminSetEnabled(owner.toString(), false)).thenReturn(ok());

        service.deactivate(partner.getId(), owner);

        verify(auth).adminSetEnabled(owner.toString(), false);
        verify(journal).recordEvent(eq("PARTNER_PERSON_DEACTIVATE"), eq(partner.getId()), any(), any());
    }

    @Test
    void deactivatingStaffDisablesLoginAndRow() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, pid(), true, "cook@example.kz", "PARTNER_STAFF");
        PartnerStaff r = row(cook, PartnerStaff.Role.PARTNER_STAFF, true);
        when(auth.adminSetEnabled(cook.toString(), false)).thenReturn(ok());

        service.deactivate(partner.getId(), cook);

        assertFalse(r.isActive());
        verify(staff).save(r);
    }

    @Test
    void activatingStaffRegrantsAccessBeforeEnablingLogin() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, "", false, "cook@example.kz", "CUSTOMER");
        PartnerStaff r = row(cook, PartnerStaff.Role.PARTNER_MANAGER, false);
        when(auth.grantStaff(cook.toString(), pid(), "PARTNER_MANAGER"))
                .thenReturn(StaffAccessResult.newBuilder().setOk(true).build());
        when(auth.adminSetEnabled(cook.toString(), true)).thenReturn(ok());

        service.activate(partner.getId(), cook);

        InOrder order = inOrder(auth);
        order.verify(auth).grantStaff(cook.toString(), pid(), "PARTNER_MANAGER");
        order.verify(auth).adminSetEnabled(cook.toString(), true);
        assertTrue(r.isActive());
        assertEquals(PartnerStaff.Role.PARTNER_MANAGER, r.getRole());
    }

    @Test
    void activationStopsWhenAccountBelongsToAnotherVenue() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, UUID.randomUUID().toString(), false, "cook@example.kz", "PARTNER_STAFF");
        row(cook, PartnerStaff.Role.PARTNER_STAFF, false);
        when(auth.grantStaff(any(), any(), any())).thenReturn(StaffAccessResult.newBuilder()
                .setOk(false).setCode("STAFF_OTHER_PARTNER").setMessage("Этот аккаунт уже привязан к другому заведению")
                .build());

        ConflictException e = assertThrows(ConflictException.class, () -> service.activate(partner.getId(), cook));

        assertEquals("STAFF_OTHER_PARTNER", e.getCode());
        verify(auth, never()).adminSetEnabled(any(), anyBoolean());
    }

    // ────────────────────────── убрать из заведения ──────────────────────────

    @Test
    void onlyOwnerCannotBeRemoved() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");

        ConflictException e = assertThrows(ConflictException.class, () -> service.remove(partner.getId(), owner));

        assertEquals("LAST_OWNER", e.getCode());
        verify(auth, never()).adminRemovePerson(any(), any());
    }

    @Test
    void removingVenueOwnerClearsPartnerLink() {
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(UUID.randomUUID(), pid(), true, "second@example.kz", "PARTNER_OWNER");
        when(auth.adminRemovePerson(owner.toString(), pid())).thenReturn(ok());

        service.remove(partner.getId(), owner);

        assertNull(partner.getKeycloakUserId());
        verify(partners).save(partner);
        verify(journal).recordEvent(eq("PARTNER_PERSON_REMOVE"), eq(partner.getId()), any(), isNull());
    }

    @Test
    void ownerWithDeletedAccountCanBeCleanedUp() {
        when(auth.adminRemovePerson(owner.toString(), pid())).thenReturn(ok());

        service.remove(partner.getId(), owner);

        assertNull(partner.getKeycloakUserId());
    }

    @Test
    void removingStaffRevokesAccessAndDropsRow() {
        UUID cook = UUID.randomUUID();
        account(owner, pid(), true, "owner@example.kz", "PARTNER");
        account(cook, pid(), true, "cook@example.kz", "PARTNER_STAFF", "CUSTOMER");
        PartnerStaff r = row(cook, PartnerStaff.Role.PARTNER_STAFF, true);
        when(auth.revokeStaff(cook.toString(), pid())).thenReturn(StaffAccessResult.newBuilder().setOk(true).build());

        service.remove(partner.getId(), cook);

        verify(auth).revokeStaff(cook.toString(), pid());
        verify(auth, never()).adminRemovePerson(any(), any());
        verify(staff).delete(r);
        assertEquals(owner, partner.getKeycloakUserId());
    }

    @Test
    void unknownAuthFailureKeepsFallbackCode() {
        FoodSaveException e = PartnerPeopleService.failure("FAILED", "", "ACCOUNT_CREATE_FAILED",
                "Не удалось создать аккаунт");

        assertEquals("ACCOUNT_CREATE_FAILED", e.getCode());
        assertEquals("Не удалось создать аккаунт", e.getMessage());
        assertTrue(PartnerPeopleService.failure("USER_NOT_FOUND", "x", "F", "f")
                instanceof PartnerPeopleService.PersonNotFoundException);
    }
}
