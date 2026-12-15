package kz.foodsave.shared.security.idempotency;

public record IdempotentResponse(String requestHash, String responseBody) {}
