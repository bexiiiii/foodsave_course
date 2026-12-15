package kz.foodsave.supportservice.domain;

/**
 * State-machine возврата:
 *   NEW → UNDER_REVIEW → (NEEDS_INFO ↔ UNDER_REVIEW) → APPROVED → REFUNDED → CLOSED
 *                                                    ↘ REJECTED → CLOSED
 * APPROVED/REJECTED — терминальны для решения; REFUNDED ставится после исполнения платежа.
 */
public enum RefundStatus {
    NEW,
    UNDER_REVIEW,
    NEEDS_INFO,
    APPROVED,
    REJECTED,
    REFUNDED,
    CLOSED;

    public boolean isDecided() {
        return this == APPROVED || this == REJECTED || this == REFUNDED || this == CLOSED;
    }

    public boolean canTransitionTo(RefundStatus next) {
        return switch (this) {
            case NEW -> next == UNDER_REVIEW || next == APPROVED || next == REJECTED || next == NEEDS_INFO;
            case UNDER_REVIEW -> next == APPROVED || next == REJECTED || next == NEEDS_INFO;
            case NEEDS_INFO -> next == UNDER_REVIEW || next == APPROVED || next == REJECTED;
            case APPROVED -> next == REFUNDED || next == CLOSED;
            case REJECTED -> next == CLOSED;
            case REFUNDED -> next == CLOSED;
            case CLOSED -> false;
        };
    }
}
