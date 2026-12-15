package kz.foodsave.shared.domain.exception;

public class FoodSaveException extends RuntimeException {
    private final String code;

    public FoodSaveException(String code, String message) {
        super(message);
        this.code = code;
    }

    public FoodSaveException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
