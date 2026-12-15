package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.criteria.Predicate;
import kz.foodsave.adminplatform.domain.PlatformAudit;
import kz.foodsave.adminplatform.domain.Repositories.PlatformAuditRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/audit")
@Tag(name = "Audit Log")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AuditController {

    private final PlatformAuditRepository audit;

    public AuditController(PlatformAuditRepository audit) {
        this.audit = audit;
    }

    /**
     * Журнал аудита: все действия админки и копии audit_log всех сервисов. Append-only.
     * Фильтры складываются: actorId, resourceType, resourceId, kind (CREATE|UPDATE|DELETE|STATUS|ACCESS),
     * action (код), from/to (ISO-время), success, q (подстрока в коде, объекте, причине, имени).
     */
    @Operation(summary = "Журнал аудита с фильтрами и пагинацией (свежие сверху)")
    @GetMapping
    public Page<PlatformAudit> list(@RequestParam(required = false) String resourceType,
                                    @RequestParam(required = false) String resourceId,
                                    @RequestParam(required = false) UUID actorId,
                                    @RequestParam(required = false) String kind,
                                    @RequestParam(required = false) String action,
                                    @RequestParam(required = false) Instant from,
                                    @RequestParam(required = false) Instant to,
                                    @RequestParam(required = false) Boolean success,
                                    @RequestParam(required = false) String q,
                                    Pageable pageable) {
        Specification<PlatformAudit> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (notBlank(resourceType)) p.add(cb.equal(root.get("resourceType"), resourceType));
            if (notBlank(resourceId)) p.add(cb.equal(root.get("resourceId"), resourceId));
            if (actorId != null) p.add(cb.equal(root.get("actorId"), actorId));
            if (notBlank(kind)) p.add(cb.equal(root.get("actionKind"), kind.toUpperCase()));
            if (notBlank(action)) p.add(cb.equal(root.get("action"), action));
            if (from != null) p.add(cb.greaterThanOrEqualTo(root.<Instant>get("createdAt"), from));
            if (to != null) p.add(cb.lessThan(root.<Instant>get("createdAt"), to));
            if (success != null) p.add(cb.equal(root.get("success"), success));
            if (notBlank(q)) {
                String like = "%" + q.trim().toLowerCase().replace("%", "\\%").replace("_", "\\_") + "%";
                p.add(cb.or(
                        cb.like(cb.lower(root.<String>get("action")), like),
                        cb.like(cb.lower(root.<String>get("resourceId")), like),
                        cb.like(cb.lower(root.<String>get("actorName")), like),
                        cb.like(cb.lower(root.<String>get("comment")), like)));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
        int size = Math.min(Math.max(pageable.getPageSize(), 1), 200);
        Pageable page = PageRequest.of(pageable.getPageNumber(), size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return audit.findAll(spec, page);
    }

    @Operation(summary = "Типы объектов, встречающиеся в журнале (для фильтра)")
    @GetMapping("/resource-types")
    public List<String> resourceTypes() {
        return audit.distinctResourceTypes();
    }

    public record ActorOption(UUID id, String name, String roleName) {}

    @Operation(summary = "Инициаторы, встречающиеся в журнале (для фильтра)")
    @GetMapping("/actors")
    public List<ActorOption> actors() {
        return audit.distinctActors().stream()
                .map(r -> new ActorOption((UUID) r[0], (String) r[1], (String) r[2]))
                .sorted(Comparator.comparing((ActorOption a) -> a.name() == null ? "~" : a.name().toLowerCase()))
                .toList();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
