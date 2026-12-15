package kz.foodsave.shared.domain.exception;

public class ConflictException extends FoodSaveException {
    public ConflictException(String message) {
        super("CONFLICT", message);
    }

    /**
     * Конфликт состояния со своим кодом. Клиенту нужен не общий CONFLICT, а
     * причина, по которой можно решить, что показать: «сначала оплатите»
     * и «заказ уже выдан» — это разные экраны.
     */
    public ConflictException(String code, String message) {
        super(code, message);
    }
}
