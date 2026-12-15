package kz.foodsave.analyticsservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BiRepositoryTest {

    @Mock private EntityManager entityManager;
    @Mock private Query today;
    @Mock private Query period;
    @Mock private Query buyers;
    @Mock private Query top;

    @Test
    void platformCeoDashboardDoesNotBindUntypedNullPartnerId() {
        var repository = new BiRepository();
        ReflectionTestUtils.setField(repository, "em", entityManager);
        when(entityManager.createNativeQuery(anyString())).thenReturn(today, period, buyers, top);
        when(today.getSingleResult()).thenReturn(new Object[] {0L, BigDecimal.ZERO});
        when(period.getSingleResult()).thenReturn(new Object[] {0L, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 0L, 0L, 0L});
        when(buyers.getSingleResult()).thenReturn(new Object[] {0L, 0L});
        when(top.getResultList()).thenReturn(List.of());

        repository.ceoDashboard(Instant.parse("2026-10-13T00:00:00Z"),
                Instant.parse("2026-09-13T00:00:00Z"), null);

        var sql = ArgumentCaptor.forClass(String.class);
        verify(entityManager, times(4)).createNativeQuery(sql.capture());
        assertFalse(sql.getAllValues().stream().anyMatch(query -> query.contains(":partnerId")));
    }

    /** Ежедневный отчёт: окно закрыто справа, но блок «сегодня» не получает :periodTo. */
    @Test
    void boundedCeoDashboardBindsPeriodEndOnlyForPeriodQueries() {
        var repository = new BiRepository();
        ReflectionTestUtils.setField(repository, "em", entityManager);
        when(entityManager.createNativeQuery(anyString())).thenReturn(today, period, buyers, top);
        when(today.getSingleResult()).thenReturn(new Object[] {0L, BigDecimal.ZERO});
        when(period.getSingleResult()).thenReturn(new Object[] {0L, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 0L, 0L, 0L});
        when(buyers.getSingleResult()).thenReturn(new Object[] {0L, 0L});
        when(top.getResultList()).thenReturn(List.of());
        Instant from = Instant.parse("2026-10-27T19:00:00Z");
        Instant to = Instant.parse("2026-10-28T19:00:00Z");

        repository.ceoDashboard(to, from, to, null);

        var sql = ArgumentCaptor.forClass(String.class);
        verify(entityManager, times(4)).createNativeQuery(sql.capture());
        assertFalse(sql.getAllValues().get(0).contains(":periodTo"));
        assertTrue(sql.getAllValues().subList(1, 4).stream().allMatch(q -> q.contains("created_at < :periodTo")));
        verify(today, never()).setParameter(eq("periodTo"), any(Instant.class));
        verify(period).setParameter("periodTo", to);
        verify(buyers).setParameter("periodTo", to);
        verify(top).setParameter("periodTo", to);
    }

    /** Cash-flow за выбранные даты: окно закрыто справа и по точке на каждый день, пустые — нули. */
    @Test
    void cashFlowForDateRangeHasOnePointPerDay() {
        var repository = new BiRepository();
        ReflectionTestUtils.setField(repository, "em", entityManager);
        when(entityManager.createNativeQuery(anyString())).thenReturn(period);
        when(period.getResultList()).thenReturn(List.<Object[]>of(
                new Object[] {java.time.LocalDate.of(2026, 10, 13), new BigDecimal("1000"), new BigDecimal("200")}));
        AnalyticsWindow w = AnalyticsWindow.ofDates("2026-10-12", "2026-10-14");

        var points = repository.cashFlowDaily(w);

        var sql = ArgumentCaptor.forClass(String.class);
        verify(entityManager).createNativeQuery(sql.capture());
        assertTrue(sql.getValue().contains("created_at < :to"));
        assertTrue(sql.getValue().contains("AT TIME ZONE 'Asia/Almaty'"));
        verify(period).setParameter("from", w.from());
        verify(period).setParameter("to", w.to());
        assertEquals(3, points.size());
        assertEquals(java.time.LocalDate.of(2026, 10, 12), points.get(0).day());
        assertEquals(0.0, points.get(0).inflow());
        assertEquals(800.0, points.get(1).net());
        assertEquals(java.time.LocalDate.of(2026, 10, 14), points.get(2).day());
    }

    /** Воронка считает события под теми именами, что шлёт приложение, а не только старыми. */
    @Test
    void clientFunnelCountsEventsTheAppActuallySends() {
        var repository = new BiRepository();
        ReflectionTestUtils.setField(repository, "em", entityManager);
        when(entityManager.createNativeQuery(anyString())).thenReturn(today);
        when(today.getSingleResult()).thenReturn(1L);

        var steps = repository.clientFunnel(Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-31T00:00:00Z"));

        assertEquals(List.of("APP_OPEN", "VIEW_BOX", "ADD_CART", "CHECKOUT", "PURCHASE"),
                steps.stream().map(s -> s.step()).toList());
        var types = ArgumentCaptor.forClass(Object.class);
        verify(today, times(5)).setParameter(eq("types"), types.capture());
        assertTrue(((List<?>) types.getAllValues().get(1)).contains("OFFER_VIEWED"));
        assertTrue(((List<?>) types.getAllValues().get(2)).contains("ADD_TO_CART"));
        assertTrue(((List<?>) types.getAllValues().get(4)).contains("BOOKING_CREATED"));
    }
}
