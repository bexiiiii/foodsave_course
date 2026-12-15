package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.Payout;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Журнал выплаты: каждое решение админа пишет статус «было → стало». */
class PayoutAuditTest {

    private final Repos.PayoutRepo repo = mock(Repos.PayoutRepo.class);
    private final AuditLogRepository audit = mock(AuditLogRepository.class);
    private final UUID admin = UUID.randomUUID();
    private PayoutService service;

    @BeforeEach
    void setUp() {
        service = new PayoutService(repo, mock(Repos.PayoutAccountRepo.class), mock(LedgerService.class),
                new BigDecimal("5000"), new BigDecimal("250"), new BigDecimal("500000"));
        service.setAuditLog(audit);
    }

    private Payout stored() {
        Payout p = new Payout(UUID.randomUUID(), new BigDecimal("120000"), new BigDecimal("250"),
                UUID.randomUUID(), UUID.randomUUID());
        when(repo.findByIdForUpdate(p.getId())).thenReturn(Optional.of(p));
        return p;
    }

    private static String field(AuditLog log, String name) throws Exception {
        var f = AuditLog.class.getDeclaredField(name);
        f.setAccessible(true);
        return (String) f.get(log);
    }

    @Test
    void approveThenMarkPaidAreAudited() throws Exception {
        Payout p = stored();

        service.approve(p.getId(), admin);
        service.markPaid(p.getId(), "HB-1");

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit, times(2)).save(saved.capture());
        List<AuditLog> logs = saved.getAllValues();
        assertThat(logs.get(0).getAction()).isEqualTo("PAYOUT_APPROVE");
        assertThat(logs.get(0).getActorUserId()).isEqualTo(admin);
        assertThat(logs.get(0).getResourceId()).isEqualTo(p.getId());
        assertThat(field(logs.get(0), "beforeData")).isEqualTo("{\"status\":\"REQUESTED\"}");
        assertThat(field(logs.get(0), "afterData")).isEqualTo("{\"status\":\"APPROVED\"}");
        assertThat(logs.get(1).getAction()).isEqualTo("PAYOUT_MARK_PAID");
        assertThat(field(logs.get(1), "afterData")).isEqualTo("{\"status\":\"PAID\",\"bankReference\":\"HB-1\"}");
    }

    @Test
    void rejectReasonIsEscaped() throws Exception {
        Payout p = stored();

        service.reject(p.getId(), admin, "IBAN \"не тот\"\nпроверить");

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit).save(saved.capture());
        assertThat(field(saved.getValue(), "afterData"))
                .isEqualTo("{\"status\":\"REJECTED\",\"reason\":\"IBAN \\\"не тот\\\"\\nпроверить\"}");
    }

    @Test
    void jsonKeepsNullValues() {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("status", "PAID");
        m.put("bankReference", null);
        assertThat(PayoutService.json(m)).isEqualTo("{\"status\":\"PAID\",\"bankReference\":null}");
        assertThat(PayoutService.json(Map.of())).isEqualTo("{}");
    }
}
