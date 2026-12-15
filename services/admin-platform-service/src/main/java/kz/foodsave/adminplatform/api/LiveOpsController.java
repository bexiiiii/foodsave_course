package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.adminplatform.messaging.LiveOpsBridge;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Live Operations (screen 117): WS-топик /topic/admin/live-ops + REST-снэпшот последних событий. */
@RestController
@RequestMapping("/api/v1/admin/live-ops")
@Tag(name = "Live Operations")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class LiveOpsController {

    private final LiveOpsBridge bridge;

    public LiveOpsController(LiveOpsBridge bridge) {
        this.bridge = bridge;
    }

    @Operation(summary = "Последние события ленты (для первичной отрисовки; live — по WS /ws → /topic/admin/live-ops)")
    @GetMapping("/recent")
    public List<Map<String, Object>> recent(@RequestParam(defaultValue = "50") int limit) {
        return bridge.recentEvents(limit);
    }
}
