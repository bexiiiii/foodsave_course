package kz.foodsave.shared.security.web;

import jakarta.servlet.http.HttpServletRequest;
import kz.foodsave.shared.domain.web.ApiError;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * @PreAuthorize-отказ должен быть 403 PERMISSION_DENIED, а не 500 INTERNAL_ERROR
 * (generic-handler в GlobalExceptionHandler перехватывал его как Exception).
 * Order(-1) — выигрывает у GlobalExceptionHandler.
 */
@RestControllerAdvice
@Order(-1)
public class SecurityExceptionHandler {

    @ExceptionHandler({AuthorizationDeniedException.class, AccessDeniedException.class})
    public ResponseEntity<ApiError> handleDenied(RuntimeException ex, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiError.of("PERMISSION_DENIED", "Недостаточно прав для этого действия",
                        403, req.getRequestURI()));
    }
}
