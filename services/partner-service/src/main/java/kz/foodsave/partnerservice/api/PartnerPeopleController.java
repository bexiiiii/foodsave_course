package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.partnerservice.application.PartnerPeopleService;
import kz.foodsave.shared.domain.web.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Админка: люди заведения — владельцы и сотрудники. Аккаунт заводится сразу,
 * без письма-приглашения; пароль задаёт администратор.
 */
@RestController
@RequestMapping("/api/v1/admin/partners/{partnerId}/people")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Partner People (Admin)")
public class PartnerPeopleController {

    private final PartnerPeopleService people;

    public PartnerPeopleController(PartnerPeopleService people) {
        this.people = people;
    }

    // ────────────────────────── DTOs ──────────────────────────

    /** Пароль уходит транзитом в Keycloak и нигде не логируется. */
    public record CreatePersonRequest(
            @NotBlank(message = "Укажите имя") @Size(max = 100, message = "Имя слишком длинное") String firstName,
            @NotBlank(message = "Укажите фамилию") @Size(max = 100, message = "Фамилия слишком длинная") String lastName,
            @Email(message = "Неверный email") @Size(max = 254, message = "Email слишком длинный") String email,
            @Size(max = 32, message = "Телефон слишком длинный") String phone,
            @NotNull(message = "Укажите пароль")
            @Size(min = 8, max = 128, message = "Пароль должен быть не короче 8 символов") String password,
            @NotBlank(message = "Укажите роль") String role
    ) {
        @Override
        public String toString() {
            return "CreatePersonRequest[firstName=" + firstName + ", lastName=" + lastName + ", email=" + email
                    + ", phone=" + phone + ", role=" + role + ", password=***]";
        }
    }

    /** Любое поле можно не передавать — оно не меняется. */
    public record UpdatePersonRequest(
            @Size(max = 100, message = "Имя слишком длинное") String firstName,
            @Size(max = 100, message = "Фамилия слишком длинная") String lastName,
            @Email(message = "Неверный email") @Size(max = 254, message = "Email слишком длинный") String email,
            @Size(max = 32, message = "Телефон слишком длинный") String phone,
            String role
    ) {}

    public record SetPasswordRequest(
            @NotNull(message = "Укажите пароль")
            @Size(min = 8, max = 128, message = "Пароль должен быть не короче 8 символов") String password
    ) {
        @Override
        public String toString() {
            return "SetPasswordRequest[password=***]";
        }
    }

    // ────────────────────────── Endpoints ──────────────────────────

    @Operation(summary = "Admin: люди заведения",
            description = "Владельцы и сотрудники (и отключённые) с данными входа из Keycloak.")
    @GetMapping
    public ResponseEntity<List<PartnerPeopleService.Person>> list(@PathVariable UUID partnerId) {
        return ResponseEntity.ok(people.list(partnerId));
    }

    @Operation(summary = "Admin: завести человека заведения",
            description = "Аккаунт сразу включён, без письма. Роль: OWNER, MANAGER или STAFF.")
    @PostMapping
    public ResponseEntity<PartnerPeopleService.Person> create(@PathVariable UUID partnerId,
                                                              @Valid @RequestBody CreatePersonRequest req) {
        return ResponseEntity.ok(people.create(partnerId, req.firstName(), req.lastName(), req.email(),
                req.phone(), req.password(), req.role()));
    }

    @Operation(summary = "Admin: изменить данные входа или роль сотрудника")
    @PatchMapping("/{keycloakUserId}")
    public ResponseEntity<PartnerPeopleService.Person> update(@PathVariable UUID partnerId,
                                                              @PathVariable UUID keycloakUserId,
                                                              @Valid @RequestBody UpdatePersonRequest req) {
        return ResponseEntity.ok(people.update(partnerId, keycloakUserId, req.firstName(), req.lastName(),
                req.email(), req.phone(), req.role()));
    }

    @Operation(summary = "Admin: задать новый пароль", description = "Все сессии человека завершаются.")
    @PostMapping("/{keycloakUserId}/password")
    public ResponseEntity<Void> setPassword(@PathVariable UUID partnerId, @PathVariable UUID keycloakUserId,
                                            @Valid @RequestBody SetPasswordRequest req) {
        people.setPassword(partnerId, keycloakUserId, req.password());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Admin: отключить вход")
    @PostMapping("/{keycloakUserId}/deactivate")
    public ResponseEntity<Void> deactivate(@PathVariable UUID partnerId, @PathVariable UUID keycloakUserId) {
        people.deactivate(partnerId, keycloakUserId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Admin: включить вход")
    @PostMapping("/{keycloakUserId}/activate")
    public ResponseEntity<Void> activate(@PathVariable UUID partnerId, @PathVariable UUID keycloakUserId) {
        people.activate(partnerId, keycloakUserId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Admin: убрать из заведения", description = "Аккаунт остаётся, снимаются доступ и роли заведения.")
    @DeleteMapping("/{keycloakUserId}")
    public ResponseEntity<Void> remove(@PathVariable UUID partnerId, @PathVariable UUID keycloakUserId) {
        people.remove(partnerId, keycloakUserId);
        return ResponseEntity.noContent().build();
    }

    /** Общий обработчик отдал бы 400 — а это «нет такого человека/заведения». */
    @ExceptionHandler(PartnerPeopleService.PersonNotFoundException.class)
    public ResponseEntity<ApiError> notFound(PartnerPeopleService.PersonNotFoundException e,
                                             jakarta.servlet.http.HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiError.of(e.getCode(), e.getMessage(), 404, req.getRequestURI()));
    }
}
