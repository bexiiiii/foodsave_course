package kz.foodsave.partnerservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import kz.foodsave.partnerservice.domain.CuisineCategoryRepository;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerRepository;
import kz.foodsave.partnerservice.domain.PartnerStatus;
import kz.foodsave.partnerservice.domain.PlatformCategoryRepository;
import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.messaging.EventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PartnerServiceModerationTest {

    private PartnerRepository repo;
    private EventPublisher events;
    private AuditLogRepository audit;
    private PartnerService service;
    private Partner partner;

    @BeforeEach
    void setUp() {
        repo = mock(PartnerRepository.class);
        events = mock(EventPublisher.class);
        audit = mock(AuditLogRepository.class);
        service = new PartnerService(repo, events, audit,
                mock(CuisineCategoryRepository.class), mock(PlatformCategoryRepository.class));
        partner = new Partner(UUID.randomUUID(), "FS-KZ-P-1", "Пекарня", "bakery", UUID.randomUUID(), "ru");
        when(repo.findById(partner.getId())).thenReturn(Optional.of(partner));
    }

    @Test
    void resumeRestoresSuspendedPartnerWithoutApprovedEvent() {
        partner.approve();
        service.suspend(partner.getId(), "жалобы покупателей");

        Partner resumed = service.resume(partner.getId(), null);

        assertEquals(PartnerStatus.ACTIVE, resumed.getStatus());
        assertTrue(resumed.isActive());
        verifyNoInteractions(events);
        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit, org.mockito.Mockito.times(2)).save(saved.capture());
        assertEquals("PARTNER_SUSPEND", saved.getAllValues().get(0).getAction());
        assertEquals("PARTNER_RESUME", saved.getAllValues().get(1).getAction());
    }

    @Test
    void resumeRejectsPartnerThatIsNotSuspended() {
        assertThrows(ConflictException.class, () -> service.resume(partner.getId(), null));
        assertEquals(PartnerStatus.PENDING, partner.getStatus());
        verify(audit, org.mockito.Mockito.never()).save(any());
    }
}
