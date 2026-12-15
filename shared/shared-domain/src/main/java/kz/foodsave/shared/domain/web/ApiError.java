package kz.foodsave.shared.domain.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(
        String code,
        String message,
        int status,
        Instant timestamp,
        String path,
        Map<String, String> details
) {
    public static ApiError of(String code, String message, int status, String path) {
        return new ApiError(code, message, status, Instant.now(), path, null);
    }
}
