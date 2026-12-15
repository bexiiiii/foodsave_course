package kz.foodsave.userservice.domain;

/**
 * Видимый статус вместо голого числа: пользователю и заведению незачем
 * знать, что у него 73/100 — им нужно понимать, что это значит для брони.
 */
public enum TrustBand {
    RELIABLE,
    ATTENTION,
    RISK,
    RESTRICTED
}
