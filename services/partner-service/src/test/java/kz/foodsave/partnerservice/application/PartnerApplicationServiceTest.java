package kz.foodsave.partnerservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.foodsave.partnerservice.api.dto.PartnerApplicationDtos;
import kz.foodsave.partnerservice.api.dto.PartnerApplicationDtos.DayHours;
import kz.foodsave.partnerservice.api.dto.PartnerApplicationDtos.SubmitRequest;
import kz.foodsave.partnerservice.domain.CuisineCategory;
import kz.foodsave.partnerservice.domain.CuisineCategoryRepository;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerApplication;
import kz.foodsave.partnerservice.domain.PartnerApplicationRepository;
import kz.foodsave.partnerservice.grpc.AuthOwnerClient;
import kz.foodsave.proto.auth.CreatePendingPartnerOwnerResponse;
import kz.foodsave.proto.auth.PartnerOwnerResult;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.messaging.EventPublisher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

class PartnerApplicationServiceTest {

    private static final LocalTime NINE = LocalTime.of(9, 0);
    private static final LocalTime TWENTY_ONE = LocalTime.of(21, 0);

    private static Validator validator;

    private PartnerApplicationRepository repo;
    private PartnerService partners;
    private AvailabilityService availability;
    private AuthOwnerClient auth;
    private CuisineCategoryRepository categories;
    private PartnerApplicationService service;

    @BeforeAll
    static void initValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @BeforeEach
    void setUp() {
        repo = mock(PartnerApplicationRepository.class);
        partners = mock(PartnerService.class);
        availability = mock(AvailabilityService.class);
        auth = mock(AuthOwnerClient.class);
        categories = mock(CuisineCategoryRepository.class);
        service = new PartnerApplicationService(repo, partners, availability, auth,
                mock(EventPublisher.class), mock(StringRedisTemplate.class), categories);
        when(repo.save(any(PartnerApplication.class))).thenAnswer(inv -> inv.getArgument(0));
        when(auth.createPendingOwner(anyString(), anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString()))
                .thenReturn(CreatePendingPartnerOwnerResponse.newBuilder()
                        .setStatus(CreatePendingPartnerOwnerResponse.Status.OK)
                        .setKeycloakUserId(UUID.randomUUID().toString()).build());
        CuisineCategory desserts = category("desserts", "DISH", false);
        CuisineCategory pastry = category("pastry", "DISH", false);
        CuisineCategory archived = category("archived", "DISH", true);
        CuisineCategory bakery = category("bakery", "ESTABLISHMENT", false);
        when(categories.findBySlugIn(anyCollection())).thenReturn(List.of(desserts, pastry, archived, bakery));
    }

    // ── валидация формы ─────────────────────────────────────────────────

    @Test
    void minimalRequestWithoutNewFieldsIsValid() {
        assertTrue(validator.validate(request(null, null, null, null)).isEmpty());
    }

    @Test
    void fullRequestIsValid() {
        assertTrue(validator.validate(request(List.of("desserts"), List.of(1, 2, 3, 4, 5),
                List.of(new DayHours(5, NINE, LocalTime.of(23, 0))), "123456789012")).isEmpty());
    }

    @Test
    void binMustBeTwelveDigits() {
        Set<ConstraintViolation<SubmitRequest>> v = validator.validate(request(null, null, null, "12345"));
        assertEquals(1, v.size());
        assertEquals("БИН/ИИН — 12 цифр", v.iterator().next().getMessage());
        assertEquals(1, validator.validate(request(null, null, null, "12345678901a")).size());
        // Пустое поле формы — как не переданное.
        assertTrue(validator.validate(request(null, null, null, "")).isEmpty());
    }

    @Test
    void workingDaysOutsideIsoRangeAreRejected() {
        assertEquals(1, validator.validate(request(null, List.of(0, 1), null, null)).size());
        assertEquals(1, validator.validate(request(null, List.of(1, 8), null, null)).size());
    }

    @Test
    void tooManyCuisinesAreRejected() {
        List<String> eleven = List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k");
        assertEquals(1, validator.validate(request(eleven, null, null, null)).size());
        assertEquals(1, validator.validate(request(List.of("x".repeat(101)), null, null, null)).size());
    }

    @Test
    void scheduleEntriesAreValidated() {
        assertEquals(1, validator.validate(request(null, null,
                List.of(new DayHours(9, NINE, TWENTY_ONE)), null)).size());
        assertEquals(1, validator.validate(request(null, null,
                List.of(new DayHours(1, null, TWENTY_ONE)), null)).size());
    }

    // ── сохранение ──────────────────────────────────────────────────────

    @Test
    void submitStoresDetailsAndKeepsOnlyKnownDishCuisines() {
        PartnerApplication saved = service.submit(request(
                List.of("desserts", "unknown", "bakery", "archived", "desserts", "pastry"),
                List.of(5, 1, 3),
                List.of(new DayHours(5, LocalTime.of(10, 0), LocalTime.of(2, 0))),
                "123456789012"), "1.2.3.4");

        var d = saved.getDetails();
        assertEquals(List.of("desserts", "pastry"), d.cuisineSlugs());
        assertEquals(List.of(1, 3, 5), d.workingDays());
        assertEquals(1, d.schedule().size());
        assertEquals("10:00", d.schedule().getFirst().open());
        assertEquals("02:00", d.schedule().getFirst().close());
        assertEquals("ТОО «Сладости»", d.legalName());
        assertEquals("123456789012", d.bin());
        assertEquals("ТОО", d.ownershipType());

        var resp = PartnerApplicationDtos.ApplicationResponse.from(saved);
        assertEquals(List.of("desserts", "pastry"), resp.cuisineSlugs());
        assertEquals(List.of(1, 3, 5), resp.workingDays());
        assertEquals(new DayHours(5, LocalTime.of(10, 0), LocalTime.of(2, 0)), resp.schedule().getFirst());
        assertEquals("123456789012", resp.bin());
        assertEquals("Уютная кондитерская", resp.comment());
    }

    @Test
    void submitWithoutNewFieldsReturnsEmptyDetails() {
        PartnerApplication saved = service.submit(request(null, null, null, null), "1.2.3.4");
        var resp = PartnerApplicationDtos.ApplicationResponse.from(saved);
        assertEquals(List.of(), resp.cuisineSlugs());
        assertEquals(List.of(), resp.workingDays());
        assertEquals(List.of(), resp.schedule());
        assertNull(resp.bin());
        assertNull(resp.legalName());
    }

    @Test
    void overnightCommonHoursAreAccepted() {
        SubmitRequest r = request(null, null, null, null, LocalTime.of(22, 0), LocalTime.of(4, 0));
        assertTrue(validator.validate(r).isEmpty());
        assertEquals(LocalTime.of(4, 0), service.submit(r, "1.2.3.4").getClosingTime());
    }

    @Test
    void duplicateWorkingDaysAreRejectedBeforeOwnerAccountIsCreated() {
        assertThrows(FoodSaveException.class,
                () -> service.submit(request(null, List.of(1, 1), null, null), "1.2.3.4"));
        verify(auth, never()).createPendingOwner(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    void duplicateOrEmptyScheduleDaysAreRejected() {
        assertThrows(FoodSaveException.class, () -> service.submit(request(null, null,
                List.of(new DayHours(2, NINE, TWENTY_ONE), new DayHours(2, NINE, TWENTY_ONE)), null), "ip"));
        assertThrows(FoodSaveException.class, () -> service.submit(request(null, null,
                List.of(new DayHours(2, NINE, NINE)), null), "ip"));
    }

    // ── «Принять» ───────────────────────────────────────────────────────

    @Test
    void approveAppliesWorkingDaysAndPerDayHours() {
        PartnerApplication a = service.submit(request(null, List.of(1, 2, 3, 4, 5),
                List.of(new DayHours(5, NINE, LocalTime.of(1, 0))), null), "ip");
        when(repo.findById(a.getId())).thenReturn(Optional.of(a));
        Partner partner = new Partner(a.getOwnerKeycloakUserId(), "FS-KZ-P-1", "Сладости", "slad", a.getCityId(), "ru");
        when(partners.createByAdmin(any())).thenReturn(partner);
        when(auth.activateOwner(anyString(), anyString(), anyString()))
                .thenReturn(PartnerOwnerResult.newBuilder().setOk(true).build());

        service.approve(a.getId(), null, UUID.randomUUID());

        UUID id = partner.getId();
        verify(availability).setHours(id, (short) 1, true, NINE, TWENTY_ONE);
        verify(availability).setHours(id, (short) 4, true, NINE, TWENTY_ONE);
        verify(availability).setHours(id, (short) 5, true, NINE, LocalTime.of(1, 0));
        verify(availability).setHours(id, (short) 6, false, NINE, TWENTY_ONE);
        verify(availability).setHours(id, (short) 7, false, NINE, TWENTY_ONE);
        verify(availability, never()).copyToAllDays(any(), eq(true), any(), any());
    }

    @Test
    void approveWithoutScheduleCopiesCommonHours() {
        PartnerApplication a = service.submit(request(null, null, null, null), "ip");
        when(repo.findById(a.getId())).thenReturn(Optional.of(a));
        Partner partner = new Partner(a.getOwnerKeycloakUserId(), "FS-KZ-P-2", "Сладости", "slad", a.getCityId(), "ru");
        when(partners.createByAdmin(any())).thenReturn(partner);
        when(auth.activateOwner(anyString(), anyString(), anyString()))
                .thenReturn(PartnerOwnerResult.newBuilder().setOk(true).build());

        service.approve(a.getId(), null, UUID.randomUUID());

        verify(availability).copyToAllDays(partner.getId(), true, NINE, TWENTY_ONE);
    }

    private static SubmitRequest request(List<String> cuisines, List<Integer> days, List<DayHours> schedule,
                                         String bin) {
        return request(cuisines, days, schedule, bin, NINE, TWENTY_ONE);
    }

    private static SubmitRequest request(List<String> cuisines, List<Integer> days, List<DayHours> schedule,
                                         String bin, LocalTime open, LocalTime close) {
        return new SubmitRequest("Сладости", "bakery", UUID.randomUUID(), "Алматы", "ул. Абая 10",
                new BigDecimal("43.2380"), new BigDecimal("76.9450"), open, close,
                "Айгерим", "Садыкова", "owner@example.kz", "+7 701 123 45 67", "s3cret-pass",
                "Уютная кондитерская", "ru", "PARTNER_WEB", null,
                cuisines, days, schedule,
                bin == null ? null : "ТОО «Сладости»", bin, bin == null ? null : "ТОО");
    }

    private static CuisineCategory category(String slug, String kind, boolean hidden) {
        CuisineCategory c = mock(CuisineCategory.class);
        when(c.getSlug()).thenReturn(slug);
        when(c.getKind()).thenReturn(kind);
        when(c.isHidden()).thenReturn(hidden);
        return c;
    }
}
