package kz.foodsave.orderservice.application;

import kz.foodsave.orderservice.domain.OrderStatus;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Разбор фильтров, поиска и сортировки списка заказов в админке. */
class AdminOrderSearchTest {

    @Test
    void parseStatuses_acceptsCommaListAndRepeatedParams() {
        assertThat(OrderService.parseStatuses(List.of("CANCELLED_LATE,no_show", "NO_SHOW", " READY ")))
                .containsExactly(OrderStatus.CANCELLED_LATE, OrderStatus.NO_SHOW, OrderStatus.READY);
        assertThat(OrderService.parseStatuses(null)).isEmpty();
        assertThat(OrderService.parseStatuses(List.of(""))).isEmpty();
    }

    @Test
    void parseStatuses_rejectsUnknownStatus() {
        assertThatThrownBy(() -> OrderService.parseStatuses(List.of("CONFIRMED,BOGUS")))
                .isInstanceOf(FoodSaveException.class);
    }

    @Test
    void idPrefixPattern_matchesOrderNumberCaseInsensitively() {
        assertThat(OrderService.idPrefixPattern("#1C8F8746")).isEqualTo("1c8f8746%");
        assertThat(OrderService.idPrefixPattern("1c8f8746-aa")).isEqualTo("1c8f8746-aa%");
        // Не может быть частью UUID — шаблон, который ни с чем не совпадёт.
        assertThat(OrderService.idPrefixPattern("Пекарня")).isEqualTo("~");
        assertThat(OrderService.idPrefixPattern("50%")).isEqualTo("~");
    }

    @Test
    void adminPage_defaultsToCreatedAtDesc() {
        Pageable p = OrderService.adminPage(PageRequest.of(2, 20), null);
        assertThat(p.getPageNumber()).isEqualTo(2);
        assertThat(p.getPageSize()).isEqualTo(20);
        assertThat(p.getSort().getOrderFor("createdAt").getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void adminPage_directionParamWinsOverSortDirection() {
        Pageable p = OrderService.adminPage(PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "totalAmount")), "asc");
        assertThat(p.getSort().getOrderFor("totalAmount").getDirection()).isEqualTo(Sort.Direction.ASC);
        assertThat(p.getSort().getOrderFor("id")).isNotNull();
    }

    @Test
    void adminPage_keepsSortDirectionWithoutDirectionParam() {
        Pageable p = OrderService.adminPage(PageRequest.of(0, 20, Sort.by(Sort.Direction.ASC, "createdAt")), null);
        assertThat(p.getSort().getOrderFor("createdAt").getDirection()).isEqualTo(Sort.Direction.ASC);
    }

    @Test
    void adminPage_ignoresUnknownSortField() {
        Pageable p = OrderService.adminPage(PageRequest.of(0, 20, Sort.by("customerId")), null);
        assertThat(p.getSort().getOrderFor("customerId")).isNull();
        assertThat(p.getSort().getOrderFor("createdAt").getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void adminPage_rejectsBadDirection() {
        assertThatThrownBy(() -> OrderService.adminPage(PageRequest.of(0, 20), "sideways"))
                .isInstanceOf(FoodSaveException.class);
    }

    @Test
    void labelMatching_isCaseInsensitiveSubstring() {
        UUID bakery = UUID.randomUUID();
        UUID cafe = UUID.randomUUID();
        Map<UUID, String> labels = Map.of(bakery, "Пекарня «Хлеб»", cafe, "Coffee Point");
        assertThat(AdminOrderLabels.matching(labels, "пекар", 10)).containsExactly(bakery);
        assertThat(AdminOrderLabels.matching(labels, "COFFEE", 10)).containsExactly(cafe);
        assertThat(AdminOrderLabels.matching(labels, "  ", 10)).isEmpty();
    }

    @Test
    void jsonEscape_keepsAuditJsonValid() {
        assertThat(OrderService.jsonEscape("он сказал \"нет\"\n\\")).isEqualTo("он сказал \\\"нет\\\"\\n\\\\");
    }

    @Test
    void noShowRows_sortedByRateThenCount() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        java.time.Instant last = java.time.Instant.parse("2026-10-20T10:00:00Z");
        List<Object[]> raw = List.of(
                new Object[]{a, 10L, 1L, 2L, last},
                new Object[]{b, 5L, 2L, 0L, last},
                new Object[]{c, 20L, 4L, 1L, null});
        var rows = OrderService.noShowRows(raw, Map.of(b, "Пекарня"));
        assertThat(rows.stream().map(r -> r.partnerId()).toList()).containsExactly(b, c, a);
        assertThat(rows.get(0).noShowRate()).isEqualTo(0.4);
        assertThat(rows.get(0).partnerName()).isEqualTo("Пекарня");
        assertThat(rows.get(1).partnerName()).isNull();
        assertThat(rows.get(2).lateCancels()).isEqualTo(2L);
        assertThat(rows.get(2).lastNoShowAt()).isEqualTo(last);
    }

    @Test
    void adminCompleteReason_validatesCodeAndOtherText() {
        assertThat(OrderService.normalizeAdminCompleteReason(null, null)).isEqualTo("MANUAL");
        assertThat(OrderService.normalizeAdminCompleteReason("scanner_failed", null)).isEqualTo("SCANNER_FAILED");
        assertThat(OrderService.normalizeAdminCompleteReason("OTHER", "покупатель показал чек")).isEqualTo("OTHER");
        assertThatThrownBy(() -> OrderService.normalizeAdminCompleteReason("OTHER", "  "))
                .isInstanceOf(FoodSaveException.class);
        assertThatThrownBy(() -> OrderService.normalizeAdminCompleteReason("BOGUS", null))
                .isInstanceOf(FoodSaveException.class);
    }
}
