package kz.foodsave.adminplatform.domain;

/**
 * Что делает правило. PUSH / TASK / EMAIL / STATUS_CHANGE — названия первой версии,
 * движок исполняет их как PUSH_CUSTOMER / NOTIFY_ADMIN / NOTIFY_PARTNER / SUSPEND_PARTNER.
 */
public enum ActionType {
    PUSH,
    TASK,
    RISK_FLAG,
    EMAIL,
    STATUS_CHANGE,
    /** Запись во «Входящие» админки. */
    NOTIFY_ADMIN,
    /** Пуш и сообщение во входящие приложения покупателя. */
    PUSH_CUSTOMER,
    /** Пуш команде заведения в FoodSave Partner. */
    NOTIFY_PARTNER,
    /** Приостановить заведение. */
    SUSPEND_PARTNER,
    /** Обращение в очереди поддержки. */
    SUPPORT_TICKET;

    /** Действие первой версии → действие движка. */
    public ActionType normalized() {
        return switch (this) {
            case PUSH -> PUSH_CUSTOMER;
            case TASK -> NOTIFY_ADMIN;
            case EMAIL -> NOTIFY_PARTNER;
            case STATUS_CHANGE -> SUSPEND_PARTNER;
            default -> this;
        };
    }
}
