package kz.foodsave.partnerservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import kz.foodsave.partnerservice.api.dto.PartnerDtos;
import kz.foodsave.partnerservice.domain.CuisineCategoryRepository;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerRepository;
import kz.foodsave.partnerservice.domain.PlatformCategoryRepository;
import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import kz.foodsave.shared.messaging.EventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Журнал «было → стало»: правка карточки пишет только изменившиеся поля. */
class PartnerServiceAuditTest {

    private AuditLogRepository audit;
    private PartnerService service;
    private Partner partner;

    @BeforeEach
    void setUp() {
        PartnerRepository repo = mock(PartnerRepository.class);
        audit = mock(AuditLogRepository.class);
        service = new PartnerService(repo, mock(EventPublisher.class), audit,
                mock(CuisineCategoryRepository.class), mock(PlatformCategoryRepository.class));
        partner = new Partner(UUID.randomUUID(), "FS-KZ-P-1", "Пекарня", "bakery", UUID.randomUUID(), "ru");
        partner.setAddress("Абая, 1");
        when(repo.findById(partner.getId())).thenReturn(Optional.of(partner));
    }

    /** У AuditLog нет геттеров для jsonb-колонок — читаем поле напрямую. */
    private static String field(AuditLog log, String name) throws Exception {
        var f = AuditLog.class.getDeclaredField(name);
        f.setAccessible(true);
        return (String) f.get(log);
    }

    private static PartnerDtos.UpdateRequest update(String name, String phone, String description) {
        return new PartnerDtos.UpdateRequest(name, null, null, null, null, null, null, null, null, null,
                phone, null, description);
    }

    @Test
    void updateRecordsOnlyChangedFields() throws Exception {
        service.updateById(partner.getId(), update("Пекарня \"Хлеб\"", "+7 701 000 00 00", null));

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit).save(saved.capture());
        AuditLog log = saved.getValue();
        assertEquals("PARTNER_UPDATE", log.getAction());
        assertEquals(partner.getId(), log.getResourceId());
        assertEquals("{\"name\":\"Пекарня\",\"contactPhone\":null}", field(log, "beforeData"));
        assertEquals("{\"name\":\"Пекарня \\\"Хлеб\\\"\",\"contactPhone\":\"+7 701 000 00 00\"}", field(log, "afterData"));
    }

    @Test
    void updateWithoutChangesIsNotAudited() {
        service.updateById(partner.getId(), update("Пекарня", null, null));
        verify(audit, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void blankContactClearsField() throws Exception {
        partner.setDescription("Свежий хлеб");
        service.updateById(partner.getId(), update(null, null, "  "));

        assertNull(partner.getDescription());
        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit).save(saved.capture());
        assertEquals("{\"description\":null}", field(saved.getValue(), "afterData"));
    }

    @Test
    void reasonWithQuotesAndNewlinesStaysValidJson() throws Exception {
        service.suspend(partner.getId(), "жалобы \"на\" качество\nи сроки");

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit).save(saved.capture());
        assertEquals("{\"status\":\"SUSPENDED\",\"reason\":\"жалобы \\\"на\\\" качество\\nи сроки\"}",
                field(saved.getValue(), "afterData"));
    }

    @Test
    void recordEventKeepsNullSide() throws Exception {
        service.recordEvent("PARTNER_DOCUMENT_ADD", partner.getId(), null, Map.of("kind", "CONTRACT"));

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit).save(saved.capture());
        assertNull(field(saved.getValue(), "beforeData"));
        assertEquals("{\"kind\":\"CONTRACT\"}", field(saved.getValue(), "afterData"));
    }
}
