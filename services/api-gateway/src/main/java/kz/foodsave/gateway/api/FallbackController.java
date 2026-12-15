package kz.foodsave.gateway.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * Fallback responses когда circuit breaker открыт (downstream service unavailable).
 * Возвращает 503 с понятной структурой error, чтобы frontend мог retry / показать message.
 */
@RestController
@RequestMapping("/fallback")
public class FallbackController {

    @RequestMapping(value = "/orders", method = {RequestMethod.GET, RequestMethod.POST,
            RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public ResponseEntity<Map<String, Object>> orders() {
        return service("order-service");
    }

    @RequestMapping(value = "/payments", method = {RequestMethod.GET, RequestMethod.POST,
            RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public ResponseEntity<Map<String, Object>> payments() {
        return service("payment-service");
    }

    @RequestMapping(value = "/box", method = {RequestMethod.GET, RequestMethod.POST,
            RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public ResponseEntity<Map<String, Object>> box() {
        return service("box-service");
    }

    private static ResponseEntity<Map<String, Object>> service(String name) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "error", "SERVICE_UNAVAILABLE",
                        "service", name,
                        "message", "Service temporarily unavailable. Please retry in a few seconds.",
                        "timestamp", Instant.now().toString(),
                        "retryAfterSeconds", 5
                ));
    }
}
