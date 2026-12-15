package kz.foodsave.shared.domain.exception;

public class NotFoundException extends FoodSaveException {
    public NotFoundException(String resource, String id) {
        super("NOT_FOUND", "%s not found: %s".formatted(resource, id));
    }
}
