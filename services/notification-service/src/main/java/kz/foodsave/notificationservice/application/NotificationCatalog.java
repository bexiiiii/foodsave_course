package kz.foodsave.notificationservice.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Типы уведомлений, которые админ может выключить на всю платформу.
 *
 * <p>Тип объединяет шаблоны одного смысла: «Новый бокс рядом» — это и
 * основной шаблон, и все варианты A/B-теста. Шаблоны вне каталога (тест из
 * админки, ручные рассылки, сообщения поддержки из карточки клиента)
 * выключателю не подчиняются.</p>
 */
public final class NotificationCatalog {

    public enum Audience { CUSTOMER, PARTNER, ADMIN }

    public record Type(String type, Audience audience, String title, String hint, List<String> templates) {}

    public static final List<Type> TYPES = List.of(
            // ── Покупателям ──
            new Type("ORDER_CREATED", Audience.CUSTOMER, "Заказ оплачен", "Код и время самовывоза",
                    List.of("ORDER_CREATED")),
            new Type("ORDER_READY", Audience.CUSTOMER, "Заказ собран", "Заведение отметило заказ готовым",
                    List.of("ORDER_READY")),
            new Type("ORDER_COMPLETED", Audience.CUSTOMER, "Заказ выдан", "Спасибо после выдачи",
                    List.of("ORDER_COMPLETED")),
            new Type("ORDER_CANCELLED", Audience.CUSTOMER, "Заказ отменён", "С причиной и возвратом денег",
                    List.of("ORDER_CANCELLED")),
            new Type("ORDER_EXPIRED", Audience.CUSTOMER, "Бронь снята", "Заказ не оплатили вовремя",
                    List.of("ORDER_EXPIRED")),
            new Type("PICKUP_REMINDER", Audience.CUSTOMER, "Напоминание о самовывозе", "За 2 часа и за 45 минут до конца окна",
                    List.of("PICKUP_REMINDER_2H", "PICKUP_REMINDER_45M")),
            new Type("PEAK_DIGEST_LUNCH", Audience.CUSTOMER, "Подборка на обед",
                    "Один пуш в обед: лучший бокс из зоны «Уведомить меня» и избранного",
                    List.of("PEAK_DIGEST_LUNCH")),
            new Type("PEAK_DIGEST_EVENING", Audience.CUSTOMER, "Подборка на вечер",
                    "Один пуш вечером: лучший бокс из зоны «Уведомить меня» и избранного",
                    List.of("PEAK_DIGEST_EVENING")),
            new Type("NEW_BOX_NEARBY", Audience.CUSTOMER, "Новый бокс рядом",
                    "Больше не отправляется на каждый бокс — подписчики зоны получают подборку на обед и вечер",
                    List.of("NEW_BOX_NEARBY", "NEW_BOX_LUNCH_A", "NEW_BOX_LUNCH_B", "NEW_BOX_LUNCH_C",
                            "NEW_BOX_EVENING_A", "NEW_BOX_EVENING_B", "NEW_BOX_EVENING_C")),
            new Type("FAVORITE_PARTNER_RESTOCKED", Audience.CUSTOMER, "Любимое заведение выставило боксы", null,
                    List.of("FAVORITE_PARTNER_RESTOCKED")),
            new Type("REACTIVATION", Audience.CUSTOMER, "Возврат неактивных",
                    "День 0 после регистрации; 7, 14 и 30 дней после заказа — с конкретным боксом рядом",
                    List.of("DAY0_NO_PURCHASE", "DAY7_NO_REPEAT", "DAY14_NO_REPEAT", "DAY30_DORMANT")),
            new Type("PEAK_DIGEST_HABIT", Audience.CUSTOMER, "Подборка к привычному часу",
                    "Тем, у кого есть история заказов: за 45 минут до часа, в который человек обычно заказывает",
                    List.of("PEAK_DIGEST_HABIT")),
            new Type("CART_REMINDER", Audience.CUSTOMER, "Брошенная корзина",
                    "Через 20–30 минут после добавления в корзину без заказа, пока бокс в продаже",
                    List.of("CART_REMINDER")),
            new Type("REVIEW_REQUEST", Audience.CUSTOMER, "Просьба об отзыве", "Через час после выдачи заказа",
                    List.of("REVIEW_REQUEST")),
            new Type("REORDER_SUGGESTION", Audience.CUSTOMER, "Повторить заказ",
                    "Через 2–3 дня после выдачи, если у заведения есть боксы в продаже",
                    List.of("REORDER_SUGGESTION")),
            // ── Заведениям ──
            new Type("PARTNER_NEW_ORDER", Audience.PARTNER, "Новый заказ", "Покупатель оплатил бокс",
                    List.of("PARTNER_NEW_ORDER")),
            new Type("PARTNER_ORDER_CANCELLED", Audience.PARTNER, "Покупатель отменил заказ", null,
                    List.of("PARTNER_ORDER_CANCELLED")),
            new Type("PARTNER_PICKUP_SOON", Audience.PARTNER, "Скоро выдача", "За 2 часа, если заказ ещё не собран",
                    List.of("PARTNER_PICKUP_SOON")),
            new Type("PARTNER_REVIEW_RECEIVED", Audience.PARTNER, "Новый отзыв", null,
                    List.of("PARTNER_REVIEW_RECEIVED")),
            new Type("PARTNER_BOX_SOLD_OUT", Audience.PARTNER, "Бокс распродан", null,
                    List.of("PARTNER_BOX_SOLD_OUT")),
            new Type("PARTNER_PAYOUT_STATUS", Audience.PARTNER, "Выплата", "Одобрена, отклонена или отправлена",
                    List.of("PARTNER_PAYOUT_STATUS")),
            new Type("PARTNER_APPROVED", Audience.PARTNER, "Заведение одобрено", null,
                    List.of("PARTNER_APPROVED")),
            // ── Команде (входящие админки + пуш в админку) ──
            new Type("ADMIN_PARTNER_REGISTERED", Audience.ADMIN, "Новая заявка заведения", null,
                    List.of("ADMIN_PARTNER_REGISTERED")),
            new Type("ADMIN_PARTNER_APPLICATION", Audience.ADMIN, "Заявка на подключение", "Форма «Подключить заведение»",
                    List.of("ADMIN_PARTNER_APPLICATION")),
            new Type("ADMIN_CUSTOMER_REGISTERED", Audience.ADMIN, "Новый покупатель", "Каждая регистрация в приложении",
                    List.of("ADMIN_CUSTOMER_REGISTERED")),
            new Type("ADMIN_REFUND_REQUESTED", Audience.ADMIN, "Запрос на возврат", null,
                    List.of("ADMIN_REFUND_REQUESTED")),
            new Type("ADMIN_TICKET_CREATED", Audience.ADMIN, "Новое обращение", null,
                    List.of("ADMIN_TICKET_CREATED")),
            new Type("ADMIN_TICKET_REPLY", Audience.ADMIN, "Ответ покупателя в обращении", null,
                    List.of("ADMIN_TICKET_REPLY")),
            new Type("ADMIN_DISPUTE_OPENED", Audience.ADMIN, "Спор по заказу", null,
                    List.of("ADMIN_DISPUTE_OPENED")),
            new Type("ADMIN_FRAUD_SIGNAL", Audience.ADMIN, "Сигнал антифрода", null,
                    List.of("ADMIN_FRAUD_SIGNAL")),
            new Type("ADMIN_PAYOUT_REQUESTED", Audience.ADMIN, "Запрос выплаты", null,
                    List.of("ADMIN_PAYOUT_REQUESTED")),
            new Type("ADMIN_ORDER_CANCELLED_BY_PARTNER", Audience.ADMIN, "Заведение отменило заказ", "Оплаченный заказ",
                    List.of("ADMIN_ORDER_CANCELLED_BY_PARTNER")),
            new Type("ADMIN_LOW_RATING", Audience.ADMIN, "Низкая оценка", "Отзыв на 1–2 звезды",
                    List.of("ADMIN_LOW_RATING")),
            new Type("ADMIN_REVIEW_REPORTED", Audience.ADMIN, "Жалоба на отзыв", null,
                    List.of("ADMIN_REVIEW_REPORTED")),
            new Type("ADMIN_POS_SYNC_FAILED", Audience.ADMIN, "Сбой синхронизации кассы", "Не чаще раза в 6 часов на заведение",
                    List.of("ADMIN_POS_SYNC_FAILED"))
    );

    private static final Map<String, Type> BY_TEMPLATE = new HashMap<>();
    private static final Map<String, Type> BY_TYPE = new HashMap<>();
    static {
        for (Type t : TYPES) {
            BY_TYPE.put(t.type(), t);
            for (String tpl : t.templates()) BY_TEMPLATE.put(tpl, t);
        }
    }

    private NotificationCatalog() {}

    /** Тип, которому подчиняется шаблон. Пусто — шаблон не выключается. */
    public static Optional<Type> ofTemplate(String templateId) {
        return templateId == null ? Optional.empty() : Optional.ofNullable(BY_TEMPLATE.get(templateId));
    }

    public static Optional<Type> ofType(String type) {
        return type == null ? Optional.empty() : Optional.ofNullable(BY_TYPE.get(type));
    }

    /** Подпись для журнала доставки. */
    public static String titleOfTemplate(String templateId) {
        if ("ADMIN_TEST".equals(templateId)) return "Тестовое уведомление";
        if ("BROADCAST".equals(templateId)) return "Рассылка";
        if ("SUPPORT_MESSAGE".equals(templateId)) return "Сообщение поддержки";
        if ("ADMIN_ALERT".equals(templateId)) return "Оповещение команде";
        return ofTemplate(templateId).map(Type::title).orElse(null);
    }
}
