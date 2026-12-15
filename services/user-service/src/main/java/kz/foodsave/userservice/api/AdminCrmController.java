package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.application.CrmService;
import kz.foodsave.userservice.domain.UserNote;
import kz.foodsave.userservice.domain.UserTag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/users/{userId}/crm")
@Tag(name = "CRM / Customer 360")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER','MARKETING_MANAGER')")
public class AdminCrmController {

    private final CrmService crm;

    public AdminCrmController(CrmService crm) {
        this.crm = crm;
    }

    public record TagRequest(@NotBlank String tag, String tagType) {}
    public record NoteRequest(@NotBlank String note) {}

    @Operation(summary = "Теги + заметки пользователя")
    @GetMapping
    public Map<String, Object> overview(@PathVariable UUID userId) {
        return Map.of("tags", crm.tagsOf(userId), "notes", crm.notesOf(userId));
    }

    @Operation(summary = "Добавить тег")
    @PostMapping("/tags")
    public UserTag addTag(@PathVariable UUID userId, @Valid @RequestBody TagRequest req) {
        return crm.addTag(userId, req.tag(), req.tagType(), currentAdmin());
    }

    @Operation(summary = "Удалить тег")
    @DeleteMapping("/tags")
    public ResponseEntity<Void> removeTag(@PathVariable UUID userId, @RequestParam String tag) {
        crm.removeTag(userId, tag);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Добавить заметку менеджера")
    @PostMapping("/notes")
    public UserNote addNote(@PathVariable UUID userId, @Valid @RequestBody NoteRequest req) {
        return crm.addNote(userId, req.note(), currentAdmin());
    }

    @Operation(summary = "Заметки пользователя")
    @GetMapping("/notes")
    public List<UserNote> notes(@PathVariable UUID userId) {
        return crm.notesOf(userId);
    }

    private static UUID currentAdmin() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No admin principal"));
    }
}
