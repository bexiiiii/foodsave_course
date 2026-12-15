package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.adminplatform.api.dto.AdminPlatformDtos;
import kz.foodsave.adminplatform.application.FraudService;
import kz.foodsave.adminplatform.domain.FraudStatus;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/fraud")
@Tag(name = "Fraud / Risk Monitoring")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class FraudController {

    private final FraudService fraud;

    public FraudController(FraudService fraud) {
        this.fraud = fraud;
    }

    @Operation(summary = "Список fraud-сигналов (фильтр по статусу/типу субъекта)")
    @GetMapping("/signals")
    public Page<AdminPlatformDtos.SignalResponse> signals(
            @RequestParam(required = false) FraudStatus status,
            @RequestParam(required = false) String subjectType,
            Pageable pageable) {
        return fraud.list(status, subjectType, pageable).map(AdminPlatformDtos.SignalResponse::from);
    }

    @Operation(summary = "Создать сигнал вручную")
    @PostMapping("/signals")
    public AdminPlatformDtos.SignalResponse raise(@Valid @RequestBody AdminPlatformDtos.RaiseSignalRequest req) {
        return AdminPlatformDtos.SignalResponse.from(
                fraud.raise(req.subjectType(), req.subjectId(), req.reason(), req.score(), req.detail()));
    }

    @Operation(summary = "Решение/блокировка с одного экрана (обязательный комментарий)")
    @PutMapping("/signals/{id}/resolve")
    public AdminPlatformDtos.SignalResponse resolve(
            @PathVariable UUID id, @Valid @RequestBody AdminPlatformDtos.ResolveSignalRequest req) {
        return AdminPlatformDtos.SignalResponse.from(
                fraud.resolve(id, req.status(), currentAdminId(), req.comment()));
    }

    @Operation(summary = "Пороговые правила fraud")
    @GetMapping("/thresholds")
    public List<AdminPlatformDtos.ThresholdResponse> thresholds() {
        return fraud.thresholds().stream().map(AdminPlatformDtos.ThresholdResponse::from).toList();
    }

    @Operation(summary = "Задать порог (SUPER_ADMIN)")
    @PutMapping("/thresholds")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlatformDtos.ThresholdResponse setThreshold(
            @Valid @RequestBody AdminPlatformDtos.ThresholdRequest req) {
        return AdminPlatformDtos.ThresholdResponse.from(
                fraud.upsertThreshold(req.ruleKey(), req.threshold(), req.windowDays(),
                        req.enabled(), currentAdminId()));
    }

    @Operation(summary = "Связать устройство с пользователем (детект мульти-аккаунтов)")
    @PostMapping("/device-links")
    public void linkDevice(@Valid @RequestBody AdminPlatformDtos.LinkDeviceRequest req) {
        fraud.linkDevice(req.deviceId(), req.userId());
    }

    private static UUID currentAdminId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject"));
    }
}
