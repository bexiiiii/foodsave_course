package kz.foodsave.orderservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.orderservice.api.dto.OrderDtos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Admin: все заказы платформы (screen 55). */
@RestController
@RequestMapping("/api/v1/admin/orders")
@Tag(name = "Orders (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminOrderController {

    private final kz.foodsave.orderservice.application.OrderService orders;

    public AdminOrderController(kz.foodsave.orderservice.application.OrderService orders) {
        this.orders = orders;
    }

    @Operation(summary = "Карточка заказа: состав, суммы, таймлайн статусов",
            description = "То же, что видит покупатель в своём заказе, но доступно поддержке "
                    + "без привязки к владельцу — иначе разобрать спор нельзя.")
    @GetMapping("/{id}")
    public OrderDtos.AdminOrderDetail detail(@PathVariable UUID id) {
        return orders.adminSummary(id);
    }

    @Operation(summary = "Отметить заказ выданным",
            description = "Заведение забыло подтвердить выдачу, а бокс покупатель забрал: "
                    + "поддержка закрывает заказ руками, иначе он вечно висит собранным. Тело необязательно: "
                    + "{reasonCode: SCANNER_FAILED|CODE_DICTATED|OTHER, reason} — для OTHER reason обязателен. "
                    + "Причина пишется в аудит (ORDER_ADMIN_COMPLETE) и в историю статусов (actor ADMIN, "
                    + "reason ADMIN_<код>).")
    @PostMapping("/{id}/complete")
    public OrderDtos.OrderResponse complete(@PathVariable UUID id,
                                            @Valid @RequestBody(required = false) OrderDtos.AdminCompleteRequest req) {
        if (req == null) {
            return OrderDtos.OrderResponse.from(orders.completeByAdmin(id));
        }
        return OrderDtos.OrderResponse.from(orders.completeByAdmin(id, req.reasonCode(), req.reason()));
    }

    @Operation(summary = "Журнал изменений заказа",
            description = "Записи orders.audit_log по заказу, новые сверху (до 200): кто (actorUserId, "
                    + "actorName если нашёлся в user-service), роль, действие, before/after — JSON-объекты "
                    + "состояния до и после, success, время.")
    @GetMapping("/{id}/audit")
    public List<OrderDtos.AdminAuditEntry> audit(@PathVariable UUID id) {
        return orders.adminAudit(id);
    }

    @Operation(summary = "Неявки по заведениям",
            description = "За последние days дней (1..365, по умолчанию 30) по каждому заведению: заказы "
                    + "(без PENDING/EXPIRED), noShows, noShowRate (0..1), lateCancels (CANCELLED_LATE), "
                    + "lastNoShowAt. Только заведения с не менее чем minOrders заказов (по умолчанию 5). "
                    + "Сортировка — по noShowRate по убыванию.")
    @GetMapping("/no-shows")
    public List<OrderDtos.NoShowPartnerRow> noShows(@RequestParam(defaultValue = "30") int days,
                                                    @RequestParam(defaultValue = "5") int minOrders) {
        return orders.noShowReport(days, minOrders);
    }

    @Operation(summary = "Отменить заказ (администратор)",
            description = "Для любого незавершённого заказа (PENDING / CONFIRMED / READY). Тот же путь, что "
                    + "отмена заведением: оплаченный онлайн заказ сначала возвращается целиком (не прошёл "
                    + "возврат — 409 REFUND_FAILED, заказ не тронут), бронь бокса снимается, покупатель и "
                    + "заведение получают уведомление. Статус PARTNER_CANCELLED (покупатель не штрафуется), "
                    + "cancellationReasonCode = ADMIN_CANCELLED, причина — в cancellationComment, "
                    + "в истории статусов actor ADMIN, действие пишется в аудит. Выданный заказ — 409; "
                    + "уже отменённый — возвращается как есть.")
    @PostMapping("/{id}/cancel")
    public OrderDtos.OrderResponse cancel(@PathVariable UUID id,
                                          @Valid @RequestBody OrderDtos.AdminCancelRequest req) {
        return OrderDtos.OrderResponse.from(orders.cancelByAdmin(id, req.reason()));
    }

    @Operation(summary = "Сменить статус заказа (администратор)",
            description = "status: READY (из CONFIRMED), NO_SHOW (из CONFIRMED/READY), COMPLETED (из CONFIRMED/READY "
                    + "или из NO_SHOW — наличный платёж и комиссия восстанавливаются). reason обязателен: пишется "
                    + "в аудит (ORDER_ADMIN_STATUS) вместе с тем, кто сменил. Недопустимый переход — 409.")
    @PostMapping("/{id}/status")
    public OrderDtos.OrderResponse changeStatus(@PathVariable UUID id,
                                                @Valid @RequestBody OrderDtos.AdminStatusRequest req) {
        return OrderDtos.OrderResponse.from(orders.changeStatusByAdmin(id, req.status(), req.reason()));
    }

    @Operation(summary = "Все заказы (фильтр статус/партнёр/покупатель, поиск, сортировка)",
            description = "status — один или несколько через запятую (status=CANCELLED_LATE,NO_SHOW) или "
                    + "повтором параметра. q — префикс номера заказа/id (регистр и # не важны) либо часть "
                    + "названия заведения или бокса (от 2 символов). sort=createdAt|totalAmount, "
                    + "direction=asc|desc (или sort=totalAmount,asc); по умолчанию createdAt desc.")
    @GetMapping
    public Page<OrderDtos.OrderResponse> list(@RequestParam(required = false) List<String> status,
                                              @RequestParam(required = false) UUID partnerId,
                                              @RequestParam(required = false) UUID customerId,
                                              @RequestParam(required = false) Instant from,
                                              @RequestParam(required = false) Instant to,
                                              @RequestParam(required = false) String q,
                                              @RequestParam(required = false) String direction,
                                              Pageable pageable) {
        return orders.adminOrderRows(
                kz.foodsave.orderservice.application.OrderService.parseStatuses(status),
                partnerId, customerId, from, to, q, pageable, direction);
    }
}
