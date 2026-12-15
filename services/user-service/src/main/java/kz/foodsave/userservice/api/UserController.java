package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.api.dto.UserDtos;
import kz.foodsave.userservice.application.UserService;
import kz.foodsave.userservice.domain.UserAccount;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "Users", description = "User profile management")
public class UserController {

    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    @Operation(summary = "Get current user profile (from JWT)")
    @GetMapping("/me")
    public ResponseEntity<UserDtos.UserResponse> me() {
        UUID keycloakId = currentKeycloakId();
        UserAccount u = users.byKeycloakId(keycloakId);
        return ResponseEntity.ok(UserDtos.UserResponse.from(u));
    }

    @Operation(summary = "Update current user profile")
    @PutMapping("/me")
    public ResponseEntity<UserDtos.UserResponse> updateMe(@Valid @RequestBody UserDtos.UpdateProfileRequest req) {
        UUID keycloakId = currentKeycloakId();
        UserAccount u = users.updateProfile(keycloakId, req);
        return ResponseEntity.ok(UserDtos.UserResponse.from(u));
    }

    @Operation(summary = "GDPR-style soft delete of current user")
    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteMe() {
        users.softDelete(currentKeycloakId());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Get FOODSAVE ID of current user")
    @GetMapping("/me/foodsave-id")
    public ResponseEntity<UserDtos.FoodsaveIdResponse> myFoodsaveId() {
        UserAccount u = users.byKeycloakId(currentKeycloakId());
        return ResponseEntity.ok(new UserDtos.FoodsaveIdResponse(u.getFoodsaveId()));
    }

    public record AvatarRequest(String url, String avatarUrl) {}

    @Operation(summary = "Set avatar URL: JSON {url} or {avatarUrl}; query url is also supported")
    @PostMapping("/me/avatar")
    public ResponseEntity<UserDtos.UserResponse> setAvatar(
            @RequestParam(required = false) String url,
            @RequestBody(required = false) AvatarRequest body) {
        String resolved = url;
        if (resolved == null && body != null) resolved = body.url() != null ? body.url() : body.avatarUrl();
        if (resolved == null || resolved.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Передайте url или avatarUrl в JSON");
        }
        java.net.URI uri;
        try { uri = java.net.URI.create(resolved); }
        catch (IllegalArgumentException e) { throw new FoodSaveException("BAD_REQUEST", "Некорректный URL фотографии"); }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || resolved.length() > 500) {
            throw new FoodSaveException("BAD_REQUEST", "Фотография должна иметь HTTPS URL длиной до 500 символов");
        }
        users.updateAvatar(currentKeycloakId(), resolved);
        UserAccount u = users.byKeycloakId(currentKeycloakId());
        return ResponseEntity.ok(UserDtos.UserResponse.from(u));
    }

    private static UUID currentKeycloakId() {
        return SecurityUtils.currentKeycloakId()
                .map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
    }
}
