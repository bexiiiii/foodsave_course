package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.adminplatform.application.RoleService;
import kz.foodsave.adminplatform.domain.AdminRole;
import kz.foodsave.adminplatform.domain.AdminUser;
import kz.foodsave.adminplatform.domain.PlatformAudit;
import kz.foodsave.adminplatform.domain.Repositories.PlatformAuditRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/me")
@Tag(name = "Admin Me")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER','MARKETING_MANAGER','SUPPORT_MANAGER')")
public class AdminMeController {

    private final RoleService roles;
    private final PlatformAuditRepository audit;

    public AdminMeController(RoleService roles, PlatformAuditRepository audit) {
        this.roles = roles;
        this.audit = audit;
    }

    @Operation(summary = "Эффективные права текущего администратора (для UI permission-state)")
    @GetMapping("/permissions")
    public Set<String> myPermissions() {
        UUID adminId = currentId();
        if (SecurityUtils.hasRole("SUPER_ADMIN")) return Set.of("*");
        // Шлюз спрашивает этот же эндпоинт (с токеном админа) перед каждым /api/v1/admin/** запросом.
        return roles.effectivePermissionsForUser(adminId, SecurityUtils.hasRole("ADMIN"));
    }

    /** Профиль «Мой профиль»: имя, контакты, роль и права. Пароль меняется через POST /api/v1/me/password. */
    public record MeResponse(UUID id, String name, String firstName, String lastName, String email,
                             String phone, String roleName, boolean superAdmin, Set<String> permissions,
                             Instant createdAt, Instant lastActive) {}

    @Operation(summary = "Мой профиль администратора")
    @GetMapping
    public MeResponse me() {
        UUID id = currentId();
        var jwt = SecurityUtils.currentJwt().orElse(null);
        String email = jwt == null ? null : jwt.getClaimAsString("email");
        String given = jwt == null ? null : jwt.getClaimAsString("given_name");
        String family = jwt == null ? null : jwt.getClaimAsString("family_name");
        String phone = jwt == null ? null : jwt.getClaimAsString("phone");
        boolean superAdmin = SecurityUtils.hasRole("SUPER_ADMIN");
        AdminUser u = roles.adminUser(id).orElse(null);
        String roleName = superAdmin ? "SUPER_ADMIN" : RoleService.DEFAULT_ADMIN_ROLE;
        if (u != null && u.getRoleId() != null) {
            AdminRole r = roles.getRole(u.getRoleId());
            roleName = r.getName();
        } else if (u != null) {
            roleName = superAdmin ? "SUPER_ADMIN" : null;
        }
        String first = u != null && u.getFirstName() != null ? u.getFirstName() : given;
        String last = u != null && u.getLastName() != null ? u.getLastName() : family;
        String name = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
        return new MeResponse(id, name.isEmpty() ? email : name, first, last,
                u != null && !u.getEmail().isBlank() ? u.getEmail() : email,
                u != null && u.getPhone() != null ? u.getPhone() : phone,
                roleName, superAdmin, myPermissions(),
                u == null ? null : u.getCreatedAt(), u == null ? null : u.getLastActive());
    }

    @Operation(summary = "Мои последние действия в журнале аудита")
    @GetMapping("/audit")
    public Page<PlatformAudit> myAudit(@RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        UUID id = currentId();
        return audit.findAll((root, q, cb) -> cb.equal(root.get("actorId"), id),
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                        Sort.by(Sort.Direction.DESC, "createdAt")));
    }

    private static UUID currentId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject"));
    }
}
