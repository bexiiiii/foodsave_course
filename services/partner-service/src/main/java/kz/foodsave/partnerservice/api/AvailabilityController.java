package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.partnerservice.application.AvailabilityService;
import kz.foodsave.partnerservice.domain.PartnerAvailability;
import kz.foodsave.partnerservice.domain.PartnerHoliday;
import kz.foodsave.partnerservice.domain.PartnerHours;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/partners/me/availability")
@Tag(name = "Availability / Service Hours")
@PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER')")
public class AvailabilityController {

    private final AvailabilityService availability;

    public AvailabilityController(AvailabilityService availability) {
        this.availability = availability;
    }

    public record TempCloseRequest(String reason, Instant until) {}
    public record HoursRequest(@NotNull Short dayOfWeek, boolean working, LocalTime openTime, LocalTime closeTime) {}
    public record CopyAllRequest(boolean working, LocalTime openTime, LocalTime closeTime) {}
    public record HolidayRequest(@NotNull LocalDate date, boolean closed, LocalTime openTime, LocalTime closeTime) {}

    @Operation(summary = "Текущее состояние приёма заказов")
    @GetMapping
    // Приём заказов на смене включает и выключает сотрудник, а не только владелец.
    @PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER','PARTNER_STAFF')")
    public PartnerAvailability state() {
        return availability.state(currentPartnerId());
    }

    @Operation(summary = "Включить/выключить приём заказов")
    @PutMapping("/accepting")
    // Приём заказов на смене включает и выключает сотрудник, а не только владелец.
    @PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER','PARTNER_STAFF')")
    public PartnerAvailability setAccepting(@RequestParam boolean accepting) {
        return availability.setAccepting(currentPartnerId(), accepting);
    }

    @Operation(summary = "Временно закрыть заведение")
    @PostMapping("/temp-close")
    public PartnerAvailability tempClose(@Valid @RequestBody TempCloseRequest req) {
        return availability.tempClose(currentPartnerId(), req.reason(), req.until());
    }

    @Operation(summary = "Часы работы по дням")
    @GetMapping("/hours")
    public List<PartnerHours> hours() {
        return availability.hoursOf(currentPartnerId());
    }

    @Operation(summary = "Задать часы дня")
    @PutMapping("/hours")
    public PartnerHours setHours(@Valid @RequestBody HoursRequest req) {
        return availability.setHours(currentPartnerId(), req.dayOfWeek(), req.working(),
                req.openTime(), req.closeTime());
    }

    @Operation(summary = "Скопировать на все дни")
    @PostMapping("/hours/copy-all")
    public ResponseEntity<Void> copyAll(@Valid @RequestBody CopyAllRequest req) {
        availability.copyToAllDays(currentPartnerId(), req.working(), req.openTime(), req.closeTime());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Праздничные дни")
    @GetMapping("/holidays")
    public List<PartnerHoliday> holidays() {
        return availability.holidaysOf(currentPartnerId());
    }

    @Operation(summary = "Добавить праздничный день")
    @PostMapping("/holidays")
    public PartnerHoliday addHoliday(@Valid @RequestBody HolidayRequest req) {
        return availability.addHoliday(currentPartnerId(), req.date(), req.closed(),
                req.openTime(), req.closeTime());
    }

    @Operation(summary = "Удалить праздничный день")
    @DeleteMapping("/holidays/{id}")
    public ResponseEntity<Void> removeHoliday(@PathVariable UUID id) {
        availability.removeHoliday(currentPartnerId(), id);
        return ResponseEntity.noContent().build();
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
